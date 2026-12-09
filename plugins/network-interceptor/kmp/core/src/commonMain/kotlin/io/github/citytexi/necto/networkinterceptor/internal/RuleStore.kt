package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.Clock
import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import io.github.citytexi.necto.networkinterceptor.RuleStorage
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.coroutines.cancellation.CancellationException

/** A claim on one application of a rule (contract section 6). Valid only for the rule instance that issued it. */
internal sealed class Reservation(
    val ruleId: String,
    internal val generation: Long,
) {
    /** The rule has no `remaining`: consuming only counts the hit. */
    class Unlimited internal constructor(
        ruleId: String,
        generation: Long,
    ) : Reservation(ruleId, generation)

    class Limited internal constructor(
        ruleId: String,
        generation: Long,
    ) : Reservation(ruleId, generation)
}

/**
 * Holds the rules in application order. Handlers and the engine read and update rules only through here.
 * One lock guards the list and the reservations; disk I/O runs outside it on [scope].
 */
internal class RuleStore(
    private val storage: RuleStorage,
    private val clock: Clock,
    private val logger: InterceptorLogger,
    private val scope: CoroutineScope,
) {
    private class Entry(
        var rule: JsonObject,
        var hitCount: Long,
        var lastHitAt: Long?,
        var lastError: JsonObject?,
        val extra: JsonObject,
        var generation: Long,
    ) {
        var outstanding: Int = 0
        val id: String get() = (rule["id"] as JsonPrimitive).content
        val enabled: Boolean get() = (rule["enabled"] as? JsonPrimitive)?.booleanOrNull == true
        val remaining: Long? get() = (rule["remaining"] as? JsonPrimitive)?.longOrNull

        fun toStored() = StoredRule(rule, hitCount, lastHitAt, lastError, extra)
    }

    private val lock = SynchronizedObject()
    private val entries = ArrayList<Entry>()
    private var nextGeneration = 1L
    private var topExtra = JsonObject(emptyMap())
    private var formatVersion = StorageFormat.CURRENT_VERSION
    private var savePending = false

    /** Set when the stored file could not be read or preserved: nothing is written this session. */
    @kotlin.concurrent.Volatile
    private var readOnly = false
    private val writeMutex = Mutex()

    /** Set once [load] has finished, whatever it found. */
    @kotlin.concurrent.Volatile
    private var loadFinished = false

    /**
     * Called when loading stopped before it finished (the core's scope was cancelled before or during [load]):
     * the stored file was not read, so it must never be overwritten this session.
     */
    fun abandonLoadIfUnfinished() {
        if (!loadFinished && !readOnly) {
            readOnly = true
            logger.log(
                InterceptorLogger.Level.WARN,
                "rule storage was not loaded (core scope cancelled), rules stay on disk untouched this session",
            )
        }
    }

    suspend fun load() {
        loadStored()
        loadFinished = true
    }

    private suspend fun loadStored() {
        val bytes =
            try {
                storage.read()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.log(
                    InterceptorLogger.Level.ERROR,
                    "rule storage read failed, rules stay on disk untouched this session: ${e.message}",
                )
                readOnly = true
                return
            } ?: return
        val version = StorageFormat.peekVersion(bytes)
        // A newer app version wrote this file: use what this version can read, but never rewrite it in a format
        // this version does not know (an older app installed over a newer one must not lose the newer data).
        val newer = version != null && version > StorageFormat.CURRENT_VERSION
        if (newer) {
            readOnly = true
            logger.log(
                InterceptorLogger.Level.WARN,
                "rule storage formatVersion $version is newer than ${StorageFormat.CURRENT_VERSION}: reading it, never writing it this session",
            )
        }
        val decoded =
            try {
                StorageFormat.decode(bytes)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (newer) {
                    logger.log(
                        InterceptorLogger.Level.WARN,
                        "rule storage in newer formatVersion $version cannot be read, starting empty: ${e.message}",
                    )
                    return
                }
                logger.log(InterceptorLogger.Level.ERROR, "rule storage is unreadable, starting empty: ${e.message}")
                try {
                    storage.preserveCorrupt(bytes)
                } catch (p: CancellationException) {
                    throw p
                } catch (p: Exception) {
                    logger.log(
                        InterceptorLogger.Level.ERROR,
                        "could not preserve corrupt rule storage, not overwriting it this session: ${p.message}",
                    )
                    readOnly = true
                }
                return
            }
        synchronized(lock) {
            entries.clear()
            decoded.rules.forEach { r ->
                entries.add(Entry(r.rule, r.hitCount, r.lastHitAtMilliseconds, r.lastError, r.extra, nextGeneration++))
            }
            topExtra = decoded.extra
            formatVersion = decoded.formatVersion
        }
    }

    fun snapshot(): List<StoredRule> = synchronized(lock) { entries.map { it.toStored() } }

    suspend fun set(
        rule: JsonObject,
        index: Int?,
    ): StoredRule {
        val id = (rule["id"] as JsonPrimitive).content
        val result =
            synchronized(lock) {
                val existingAt = entries.indexOfFirst { it.id == id }
                val old = if (existingAt >= 0) entries[existingAt] else null
                val entry =
                    Entry(
                        rule = rule,
                        hitCount = old?.hitCount ?: 0L,
                        lastHitAt = old?.lastHitAt,
                        lastError = null,
                        extra = old?.extra ?: JsonObject(emptyMap()),
                        generation = nextGeneration++,
                    )
                if (old != null) entries.removeAt(existingAt)
                val position =
                    when {
                        index != null -> minOf(index, entries.size)
                        old != null -> existingAt
                        else -> entries.size
                    }
                entries.add(position, entry)
                entry.toStored()
            }
        persistNowUncancellable()
        return result
    }

    suspend fun remove(id: String): Boolean {
        val removed =
            synchronized(lock) {
                val at = entries.indexOfFirst { it.id == id }
                if (at >= 0) entries.removeAt(at)
                at >= 0
            }
        if (removed) persistNowUncancellable()
        return removed
    }

    /** Returns null when the rule is missing, disabled, or has no free `remaining`. */
    fun reserve(ruleId: String): Reservation? =
        synchronized(lock) {
            val e = entries.firstOrNull { it.id == ruleId } ?: return@synchronized null
            if (!e.enabled) return@synchronized null
            val remaining = e.remaining ?: return@synchronized Reservation.Unlimited(ruleId, e.generation)
            if (remaining - e.outstanding <= 0) return@synchronized null
            e.outstanding++
            Reservation.Limited(ruleId, e.generation)
        }

    fun consume(r: Reservation) {
        val changed =
            synchronized(lock) {
                val e = entries.firstOrNull { it.id == r.ruleId && it.generation == r.generation } ?: return@synchronized false
                if (r is Reservation.Limited && e.outstanding > 0) e.outstanding--
                e.hitCount++
                e.lastHitAt = clock.nowEpochMilliseconds()
                val remaining = e.remaining
                if (remaining != null) {
                    val left = maxOf(remaining - 1, 0L)
                    val map = LinkedHashMap<String, JsonElement>(e.rule)
                    map["remaining"] = JsonPrimitive(left)
                    if (left == 0L) map["enabled"] = JsonPrimitive(false)
                    e.rule = JsonObject(map)
                }
                true
            }
        if (changed) scheduleSave()
    }

    fun release(r: Reservation) {
        if (r !is Reservation.Limited) return
        synchronized(lock) {
            val e = entries.firstOrNull { it.id == r.ruleId && it.generation == r.generation }
            if (e != null && e.outstanding > 0) e.outstanding--
        }
    }

    fun recordError(
        ruleId: String,
        reason: String,
        message: String,
    ) {
        val changed =
            synchronized(lock) {
                val e = entries.firstOrNull { it.id == ruleId } ?: return@synchronized false
                e.lastError =
                    JsonObject(
                        linkedMapOf(
                            "reason" to JsonPrimitive(reason),
                            "message" to JsonPrimitive(message),
                            "atMilliseconds" to JsonPrimitive(clock.nowEpochMilliseconds()),
                        ),
                    )
                true
            }
        if (changed) scheduleSave()
    }

    private fun scheduleSave() {
        val start =
            synchronized(lock) {
                if (savePending) {
                    false
                } else {
                    savePending = true
                    true
                }
            }
        if (!start) return
        scope.launch {
            delay(SAVE_DEBOUNCE_MILLISECONDS)
            synchronized(lock) { savePending = false }
            persistNow()
        }
    }

    private suspend fun persistNowUncancellable() = withContext(NonCancellable) { persistNow() }

    /** Encodes the latest state inside the write mutex so a slower, older write never lands last. */
    private suspend fun persistNow() {
        if (readOnly) {
            logger.log(InterceptorLogger.Level.WARN, "rule storage is read-only this session, skipping write")
            return
        }
        try {
            writeMutex.withLock {
                val bytes =
                    synchronized(lock) {
                        StorageFormat.encode(entries.map { it.toStored() }, topExtra, formatVersion)
                    }
                storage.write(bytes)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.log(InterceptorLogger.Level.ERROR, "rule storage write failed: ${e.message}")
        }
    }

    companion object {
        const val SAVE_DEBOUNCE_MILLISECONDS = 500L
    }
}
