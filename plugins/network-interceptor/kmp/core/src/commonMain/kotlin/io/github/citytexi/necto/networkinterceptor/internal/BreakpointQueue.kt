package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.Clock
import io.github.citytexi.necto.networkinterceptor.InvalidInputException
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.random.Random
import kotlin.time.TimeSource

/** How a paused call continues (contract section 7). */
internal sealed class PauseResult {
    /** `continue`: the edits are applied over the paused values; null means keep the paused value. */
    class Continue(
        val requestEdit: JsonObject?,
        val responseEdit: JsonObject?,
    ) : PauseResult()

    /** `abort`: the adapter fails the call. */
    object Abort : PauseResult()

    /** The call goes on with the paused values. [reason] is `timeout` or `disconnected`. */
    class Original(
        val reason: String,
    ) : PauseResult()
}

/**
 * Paused breakpoints, their timeout, `intercepts.resume` and the `intercepts.observe` event stream
 * (contract section 7, section 2 "연결이 끊길 때").
 *
 * The engine calls [pause] only after it decided to pause (connection and a subscriber present); the queue
 * does not check subscribers itself. Exactly one ending wins per pause: the first to claim it under the lock.
 * The winner removes the pause and broadcasts `ended` under that lock, then completes the call outside it,
 * so event order matches outcome order and a snapshot never holds an ended pause.
 *
 * Timeout and disconnect watchers run in the caller's scope, so they live exactly as long as the paused call.
 */
internal class BreakpointQueue(
    private val clock: Clock,
    private val timeSource: TimeSource,
    private val timeoutMilliseconds: Long,
    private val gate: Gate,
) {
    private class Pending(
        val id: String,
        val intercept: PausedIntercept,
        val snapshot: PausedSnapshot,
        val timing: PauseTiming,
    ) {
        val outcome = CompletableDeferred<PauseResult>()

        /** Guarded by the queue lock. */
        var ended = false
    }

    private sealed class Event {
        class Paused(
            val pending: Pending,
        ) : Event()

        class Ended(
            val interceptId: String,
            val reason: String,
        ) : Event()
    }

    private val lock = SynchronizedObject()
    private val pending = LinkedHashMap<String, Pending>()

    /**
     * Random prefix of every intercept id this queue makes. An id with this prefix that is not pending was made
     * here and has ended (`alreadyEnded`); any other id is `notFound`. No per-pause memory is kept after it ends.
     */
    private val idPrefix = randomHex(ID_PREFIX_BYTES)
    private val subscribers = mutableListOf<Channel<Event>>()

    suspend fun pause(
        ruleId: String,
        target: String,
        request: JsonObject,
        response: JsonObject?,
        snapshot: PausedSnapshot,
    ): PauseResult {
        val entry =
            Pending(
                id = newInterceptId(idPrefix),
                intercept = PausedIntercept(ruleId, target, request, response),
                snapshot = snapshot,
                timing =
                    PauseTiming(
                        atMilliseconds = clock.nowEpochMilliseconds(),
                        mark = timeSource.markNow(),
                        // Read before registering: any disconnect from here on grows the epoch past this value.
                        disconnectEpoch = gate.disconnectEpoch.value,
                    ),
            )
        synchronized(lock) {
            pending[entry.id] = entry
            subscribers.forEach { it.trySend(Event.Paused(entry)) }
        }
        if (!gate.isConnected) end(entry, PauseResult.Original(DISCONNECTED), DISCONNECTED)
        return try {
            coroutineScope {
                val timeout =
                    launch {
                        delay(timeoutMilliseconds)
                        end(entry, PauseResult.Original(TIMEOUT), TIMEOUT)
                    }
                val disconnect =
                    launch {
                        gate.disconnectEpoch.first { it != entry.timing.disconnectEpoch }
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
    fun observe(): Flow<JsonElement> =
        channelFlow<Event> {
            val inbox = Channel<Event>(Channel.UNLIMITED)
            // Register and snapshot under the lock that pause and end also hold, so no event is missed or doubled.
            val release =
                synchronized(lock) {
                    subscribers += inbox
                    pending.values.forEach { inbox.trySend(Event.Paused(it)) }
                    gate.addSubscriber()
                }
            launch {
                for (event in inbox) send(event)
            }
            awaitClose {
                synchronized(lock) { subscribers -= inbox }
                inbox.close()
                release()
            }
        }.buffer(Channel.RENDEZVOUS)
            // map runs in the collector, so remainingMilliseconds is measured when the collector takes the event.
            .map { it.toJson() }

    /** `intercepts.resume`. A rejected input throws [InvalidInputException] and leaves the pause waiting. */
    fun resume(input: JsonObject): JsonObject {
        Validator.checkResumeEnvelope(input)
        val id = (input["interceptId"] as JsonPrimitive).content
        val entry =
            synchronized(lock) { pending[id] }
                ?: return notResumed(if (isOwnId(id)) ALREADY_ENDED else NOT_FOUND)
        Validator.checkResume(input, entry.snapshot)
        val (result, reason) =
            when ((input["action"] as JsonPrimitive).content) {
                "abort" -> PauseResult.Abort to ABORTED
                else -> PauseResult.Continue(input["request"] as JsonObject?, input["response"] as JsonObject?) to RESUMED
            }
        return if (end(entry, result, reason)) {
            JsonObject(mapOf("resumed" to JsonPrimitive(true)))
        } else {
            notResumed(ALREADY_ENDED)
        }
    }

    /** Ends [entry] if nothing ended it yet; returns whether this call won. */
    private fun end(
        entry: Pending,
        result: PauseResult,
        reason: String,
    ): Boolean {
        synchronized(lock) {
            if (entry.ended) return false
            entry.ended = true
            pending.remove(entry.id)
            subscribers.forEach { it.trySend(Event.Ended(entry.id, reason)) }
        }
        entry.outcome.complete(result)
        return true
    }

    private fun isOwnId(id: String): Boolean = id.length == ID_LENGTH && id.startsWith(idPrefix) && id[idPrefix.length] == '-'

    private fun Event.toJson(): JsonObject =
        when (this) {
            is Event.Paused -> pausedJson(pending)
            is Event.Ended ->
                JsonObject(
                    mapOf(
                        "type" to JsonPrimitive("ended"),
                        "interceptId" to JsonPrimitive(interceptId),
                        "reason" to JsonPrimitive(reason),
                    ),
                )
        }

    private fun pausedJson(entry: Pending): JsonObject {
        // Contract section 7: remaining = deadlineAt - send time, both in wall clock terms. The remaining time comes
        // from the monotonic mark (as the real timeout does), and deadlineAt is the wall clock now plus it, so a device
        // clock change moves only deadlineAt, the way the contract defines it.
        val elapsed =
            entry.timing.mark
                .elapsedNow()
                .inWholeMilliseconds
                .coerceAtLeast(0)
        val remaining = (timeoutMilliseconds - elapsed).coerceAtLeast(0)
        val deadlineAt = saturatingAdd(clock.nowEpochMilliseconds(), remaining)
        val intercept =
            buildMap<String, JsonElement> {
                put("id", JsonPrimitive(entry.id))
                put("ruleId", JsonPrimitive(entry.intercept.ruleId))
                put("target", JsonPrimitive(entry.intercept.target))
                put("pausedAtMilliseconds", JsonPrimitive(entry.timing.atMilliseconds))
                put("deadlineAtMilliseconds", JsonPrimitive(deadlineAt))
                put("remainingMilliseconds", JsonPrimitive(remaining))
                put("request", entry.intercept.request)
                entry.intercept.response?.let { put("response", it) }
            }
        return JsonObject(mapOf("type" to JsonPrimitive("paused"), "intercept" to JsonObject(intercept)))
    }

    private fun notResumed(reason: String): JsonObject =
        JsonObject(mapOf("resumed" to JsonPrimitive(false), "reason" to JsonPrimitive(reason)))

    companion object {
        const val RESUMED = "resumed"
        const val ABORTED = "aborted"
        const val TIMEOUT = "timeout"
        const val CANCELLED = "cancelled"
        const val DISCONNECTED = "disconnected"
        const val NOT_FOUND = "notFound"
        const val ALREADY_ENDED = "alreadyEnded"
        const val ID_LENGTH = 36

        /** Bytes of the random id prefix: 8 hex digits, the first group of the UUID form. */
        private const val ID_PREFIX_BYTES = 4

        /** Bytes of the other four UUID groups: 24 hex digits. */
        private const val ID_RANDOM_BYTES = 12

        /** In [newInterceptId] bytes, the byte that starts the third group (UUID version) and the fourth (variant). */
        private const val VERSION_BYTE = 2
        private const val VARIANT_BYTE = 4
        private const val LOW_NIBBLE_MASK = 0x0F
        private const val VERSION_4_BITS = 0x40
        private const val VARIANT_VALUE_MASK = 0x3F
        private const val RFC_4122_VARIANT_BITS = 0x80

        /** Hex positions in [newInterceptId] where the second, third and fourth groups end. */
        private const val GROUP_2_END = 4
        private const val GROUP_3_END = 8
        private const val GROUP_4_END = 12
        private const val BYTE_MASK = 0xFF
        private const val HEX_RADIX = 16
        private const val HEX_DIGITS_PER_BYTE = 2

        /**
         * UUID version 4 form whose first 8 hex digits are [prefix]. Ids name a pause for resume; they are not
         * secrets.
         */
        fun newInterceptId(prefix: String): String {
            val bytes = Random.Default.nextBytes(ID_RANDOM_BYTES)
            bytes[VERSION_BYTE] = ((bytes[VERSION_BYTE].toInt() and LOW_NIBBLE_MASK) or VERSION_4_BITS).toByte()
            bytes[VARIANT_BYTE] = ((bytes[VARIANT_BYTE].toInt() and VARIANT_VALUE_MASK) or RFC_4122_VARIANT_BITS).toByte()
            val hex = hex(bytes)
            return listOf(
                prefix,
                hex.substring(0, GROUP_2_END),
                hex.substring(GROUP_2_END, GROUP_3_END),
                hex.substring(GROUP_3_END, GROUP_4_END),
                hex.substring(GROUP_4_END),
            ).joinToString("-")
        }

        /** [a] + [b] for b >= 0, held at [Long.MAX_VALUE] instead of wrapping to a negative number. */
        fun saturatingAdd(
            a: Long,
            b: Long,
        ): Long = if (a > Long.MAX_VALUE - b) Long.MAX_VALUE else a + b

        fun randomHex(byteCount: Int): String = hex(Random.Default.nextBytes(byteCount))

        private fun hex(bytes: ByteArray): String =
            bytes.joinToString("") { (it.toInt() and BYTE_MASK).toString(HEX_RADIX).padStart(HEX_DIGITS_PER_BYTE, '0') }
    }
}
