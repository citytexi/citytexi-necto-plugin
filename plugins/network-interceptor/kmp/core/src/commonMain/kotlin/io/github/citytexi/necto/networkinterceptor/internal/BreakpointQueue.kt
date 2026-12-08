package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.Clock
import io.github.citytexi.necto.networkinterceptor.InvalidInputException
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.random.Random

/** How a paused call continues (contract section 7). */
internal sealed class PauseResult {
    /** `continue`: the edits are applied over the paused values; null means keep the paused value. */
    class Continue(val requestEdit: JsonObject?, val responseEdit: JsonObject?) : PauseResult()

    /** `abort`: the adapter fails the call. */
    object Abort : PauseResult()

    /** The call goes on with the paused values. [reason] is `timeout` or `disconnected`. */
    class Original(val reason: String) : PauseResult()
}

/**
 * Paused breakpoints, their timeout, `intercepts.resume` and the `intercepts.observe` event stream
 * (contract section 7, section 2 "연결이 끊길 때").
 *
 * The engine calls [pause] only after it decided to pause (connection and a subscriber present); the queue
 * does not check subscribers itself. Exactly one ending wins per pause: the first to complete its deferred.
 *
 * [scope] is the core's scope. Timeout and disconnect watchers run in the caller's scope instead, so they
 * live exactly as long as the paused call even when the core scope is cancelled.
 */
@Suppress("unused")
internal class BreakpointQueue(
    private val clock: Clock,
    private val timeoutMilliseconds: Long,
    private val gate: Gate,
    private val scope: CoroutineScope,
) {
    private class Pending(
        val id: String,
        val ruleId: String,
        val target: String,
        val request: JsonObject,
        val response: JsonObject?,
        val snapshot: PausedSnapshot,
        val pausedAtMilliseconds: Long,
        val deadlineAtMilliseconds: Long,
        val disconnectEpoch: Long,
    ) {
        val outcome = CompletableDeferred<PauseResult>()
    }

    private sealed class Event {
        class Paused(val pending: Pending) : Event()
        class Ended(val interceptId: String, val reason: String) : Event()
    }

    private val lock = SynchronizedObject()
    private val pending = LinkedHashMap<String, Pending>()

    /** Ids of ended pauses, newest last, so a late resume gets `alreadyEnded` instead of `notFound`. */
    private val endedIds = LinkedHashSet<String>()
    private val subscribers = mutableListOf<Channel<Event>>()

    suspend fun pause(
        ruleId: String,
        target: String,
        request: JsonObject,
        response: JsonObject?,
        snapshot: PausedSnapshot,
    ): PauseResult {
        val now = clock.nowEpochMilliseconds()
        val entry = Pending(
            id = newInterceptId(),
            ruleId = ruleId,
            target = target,
            request = request,
            response = response,
            snapshot = snapshot,
            pausedAtMilliseconds = now,
            deadlineAtMilliseconds = now + timeoutMilliseconds,
            // Read before registering: any disconnect from here on grows the epoch past this value.
            disconnectEpoch = gate.disconnectEpoch.value,
        )
        synchronized(lock) {
            pending[entry.id] = entry
            subscribers.forEach { it.trySend(Event.Paused(entry)) }
        }
        if (!gate.isConnected) end(entry, PauseResult.Original(DISCONNECTED), DISCONNECTED)
        return try {
            coroutineScope {
                val timeout = launch {
                    delay(timeoutMilliseconds)
                    end(entry, PauseResult.Original(TIMEOUT), TIMEOUT)
                }
                val disconnect = launch {
                    gate.disconnectEpoch.first { it != entry.disconnectEpoch }
                    end(entry, PauseResult.Original(DISCONNECTED), DISCONNECTED)
                }
                try {
                    entry.outcome.await()
                } finally {
                    timeout.cancel()
                    disconnect.cancel()
                }
            }
        } catch (e: CancellationException) {
            // The placeholder result is never returned: the caller is gone.
            end(entry, PauseResult.Original(CANCELLED), CANCELLED)
            throw e
        }
    }

    /** `intercepts.observe`: pending pauses as `paused` first, then live events. */
    fun observe(): Flow<JsonElement> = channelFlow {
        val inbox = Channel<Event>(Channel.UNLIMITED)
        // Register and snapshot under the lock that pause and end also hold, so no event is missed or doubled.
        val release = synchronized(lock) {
            subscribers += inbox
            pending.values.forEach { inbox.trySend(Event.Paused(it)) }
            gate.addSubscriber()
        }
        launch {
            for (event in inbox) send(event.toJson())
        }
        awaitClose {
            synchronized(lock) { subscribers -= inbox }
            inbox.close()
            release()
        }
    }.buffer(Channel.RENDEZVOUS) // the event is built (remainingMilliseconds measured) when the collector takes it

    /** `intercepts.resume`. A rejected input throws [InvalidInputException] and leaves the pause waiting. */
    fun resume(input: JsonObject): JsonObject {
        val id = (input["interceptId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw InvalidInputException("interceptId must be a string")
        val (entry, ended) = synchronized(lock) { pending[id] to (id in endedIds) }
        if (entry == null) return notResumed(if (ended) ALREADY_ENDED else NOT_FOUND)
        Validator.checkResume(input, entry.snapshot)
        val (result, reason) = when (val action = (input["action"] as JsonPrimitive).content) {
            "abort" -> PauseResult.Abort to ABORTED
            "continue" -> PauseResult.Continue(input["request"] as JsonObject?, input["response"] as JsonObject?) to RESUMED
            else -> throw InvalidInputException("action must be continue or abort: $action")
        }
        return if (end(entry, result, reason)) {
            JsonObject(mapOf("resumed" to JsonPrimitive(true)))
        } else {
            notResumed(ALREADY_ENDED)
        }
    }

    /** Ends [entry] if nothing ended it yet; returns whether this call won. */
    private fun end(entry: Pending, result: PauseResult, reason: String): Boolean {
        if (!entry.outcome.complete(result)) return false
        synchronized(lock) {
            pending.remove(entry.id)
            endedIds += entry.id
            if (endedIds.size > ENDED_ID_LIMIT) endedIds.remove(endedIds.first())
            subscribers.forEach { it.trySend(Event.Ended(entry.id, reason)) }
        }
        return true
    }

    private fun Event.toJson(): JsonObject = when (this) {
        is Event.Paused -> pausedJson(pending)
        is Event.Ended -> JsonObject(
            mapOf(
                "type" to JsonPrimitive("ended"),
                "interceptId" to JsonPrimitive(interceptId),
                "reason" to JsonPrimitive(reason),
            ),
        )
    }

    private fun pausedJson(entry: Pending): JsonObject {
        val remaining = (entry.deadlineAtMilliseconds - clock.nowEpochMilliseconds()).coerceAtLeast(0)
        val intercept = buildMap<String, JsonElement> {
            put("id", JsonPrimitive(entry.id))
            put("ruleId", JsonPrimitive(entry.ruleId))
            put("target", JsonPrimitive(entry.target))
            put("pausedAtMilliseconds", JsonPrimitive(entry.pausedAtMilliseconds))
            put("deadlineAtMilliseconds", JsonPrimitive(entry.deadlineAtMilliseconds))
            put("remainingMilliseconds", JsonPrimitive(remaining))
            put("request", entry.request)
            entry.response?.let { put("response", it) }
        }
        return JsonObject(mapOf("type" to JsonPrimitive("paused"), "intercept" to JsonObject(intercept)))
    }

    private fun notResumed(reason: String): JsonObject =
        JsonObject(mapOf("resumed" to JsonPrimitive(false), "reason" to JsonPrimitive(reason)))

    private companion object {
        const val RESUMED = "resumed"
        const val ABORTED = "aborted"
        const val TIMEOUT = "timeout"
        const val CANCELLED = "cancelled"
        const val DISCONNECTED = "disconnected"
        const val NOT_FOUND = "notFound"
        const val ALREADY_ENDED = "alreadyEnded"
        const val ENDED_ID_LIMIT = 1024

        /** UUID version 4 form. Ids name a pause for resume; they are not secrets. */
        fun newInterceptId(): String {
            val bytes = Random.Default.nextBytes(16)
            bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x40).toByte()
            bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()
            val hex = bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
            return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-" +
                "${hex.substring(16, 20)}-${hex.substring(20)}"
        }
    }
}
