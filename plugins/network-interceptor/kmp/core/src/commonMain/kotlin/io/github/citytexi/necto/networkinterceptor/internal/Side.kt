package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.BodyChoice
import io.github.citytexi.necto.networkinterceptor.BodyPresence
import io.github.citytexi.necto.networkinterceptor.CapturedBody
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/** One side (request or response) of a call: the current value plus the body the adapter captured, if any. */
internal class Side(
    val presence: BodyPresence,
    var message: Message,
) {
    var captured: CapturedBody? = null
        private set

    /** The body state made from [captured]; identity tells "still the original body" from "replaced". */
    private var capturedState: BodyState.Bytes? = null

    /** The body exists and is readable, but the adapter has not buffered it yet. */
    val needsCapture: Boolean get() = message.body === BodyState.NotCaptured

    /** Contract section 7: the paused body can be edited only when it is whole and available. */
    val bodyEditable: Boolean
        get() =
            when (val b = message.body) {
                is BodyState.Bytes -> !b.isTruncated
                BodyState.Absent -> true
                else -> false
            }

    fun provide(body: CapturedBody) {
        val state = BodyState.Bytes(body.bytes, body.isTruncated)
        captured = body
        capturedState = state
        if (message.body === BodyState.NotCaptured) message.body = state
    }

    /** The adapter read the body after `needBody` but cannot show it: the body becomes [presence], not bytes. */
    fun markUnavailable(presence: BodyPresence) {
        if (message.body === BodyState.NotCaptured) message.body = initialBody(presence)
    }

    fun bodyChoice(): BodyChoice =
        when (val b = message.body) {
            is BodyState.Bytes -> if (b === capturedState) BodyChoice.Unchanged else BodyChoice.Replaced(b.bytes)
            else -> BodyChoice.Unchanged
        }

    /** The current body as the adapter gave it (original `byteCount`) or as a rule or edit replaced it. */
    fun currentBody(): CapturedBody? =
        when (val b = message.body) {
            is BodyState.Bytes ->
                if (b === capturedState) {
                    captured
                } else {
                    CapturedBody {
                        bytes = b.bytes
                        isTruncated = b.isTruncated
                    }
                }
            else -> null
        }

    /** Adds `body` or `bodyUnavailable` to an event Request/Response (contract section 4). */
    fun putBody(into: MutableMap<String, JsonElement>) {
        val unavailable =
            when (message.body) {
                BodyState.Streaming -> bodyUnavailable(BodyPresence.STREAMING)
                BodyState.NotReadable -> bodyUnavailable(BodyPresence.NOT_READABLE)
                else -> null
            }
        currentBody()?.let { into["body"] = eventBody(it) }
        unavailable?.let { into["bodyUnavailable"] = JsonPrimitive(it) }
    }

    companion object {
        fun initialBody(presence: BodyPresence): BodyState =
            when (presence) {
                BodyPresence.NONE -> BodyState.Absent
                BodyPresence.READABLE -> BodyState.NotCaptured
                BodyPresence.STREAMING -> BodyState.Streaming
                BodyPresence.NOT_READABLE -> BodyState.NotReadable
            }
    }
}
