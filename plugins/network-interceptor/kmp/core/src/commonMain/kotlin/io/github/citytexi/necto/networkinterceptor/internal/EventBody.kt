package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.BodyPresence
import io.github.citytexi.necto.networkinterceptor.CapturedBody
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Builds the Body object of an app event (contract section 4).
 * `byteCount` and `isTruncated` are emitted exactly as the adapter gave them.
 */
@OptIn(ExperimentalEncodingApi::class)
internal fun eventBody(captured: CapturedBody): JsonObject {
    val bytes = captured.bytes
    val (encoding, data) =
        when (val end = validUtf8Prefix(bytes, bytes.size)) {
            bytes.size -> "utf8" to bytes.decodeToString()
            // An incomplete multi-byte tail (at most 3 bytes) is dropped only for a truncated body.
            -1 -> "base64" to Base64.Default.encode(bytes)
            else ->
                if (captured.isTruncated) {
                    "utf8" to bytes.copyOfRange(0, end).decodeToString()
                } else {
                    "base64" to Base64.Default.encode(bytes)
                }
        }
    return JsonObject(
        mapOf(
            "encoding" to JsonPrimitive(encoding),
            "data" to JsonPrimitive(data),
            "byteCount" to JsonPrimitive(captured.byteCount),
            "isTruncated" to JsonPrimitive(captured.isTruncated),
        ),
    )
}

/** Contract section 4 `bodyUnavailable`: null when the body is absent or readable. */
internal fun bodyUnavailable(presence: BodyPresence): String? =
    when (presence) {
        BodyPresence.STREAMING -> "streamingBody"
        BodyPresence.NOT_READABLE -> "notReadable"
        BodyPresence.NONE, BodyPresence.READABLE -> null
    }

/**
 * Strict UTF-8 check (RFC 3629 / Unicode Table 3-7): rejects overlong forms, surrogates U+D800..U+DFFF,
 * and code points above U+10FFFF. Returns:
 * - [end] when all of `bytes[0, end)` is well-formed UTF-8;
 * - the index where an incomplete trailing sequence starts, when everything before it is well-formed and
 *   the tail is a valid prefix of a sequence (the tail is shorter than 4 bytes);
 * - -1 when the bytes are invalid.
 */
private fun validUtf8Prefix(
    bytes: ByteArray,
    end: Int,
): Int {
    var i = 0
    while (i < end) {
        val lead = bytes[i].toInt() and 0xFF
        val length: Int
        var lo = 0x80
        var hi = 0xBF
        when {
            lead < 0x80 -> length = 1
            lead in 0xC2..0xDF -> length = 2
            lead == 0xE0 -> {
                length = 3
                lo = 0xA0
            }
            lead in 0xE1..0xEC || lead in 0xEE..0xEF -> length = 3
            lead == 0xED -> {
                length = 3
                hi = 0x9F
            }
            lead == 0xF0 -> {
                length = 4
                lo = 0x90
            }
            lead in 0xF1..0xF3 -> length = 4
            lead == 0xF4 -> {
                length = 4
                hi = 0x8F
            }
            else -> return -1
        }
        for (j in 1 until length) {
            if (i + j >= end) return i
            val b = bytes[i + j].toInt() and 0xFF
            val (bLo, bHi) = if (j == 1) lo to hi else 0x80 to 0xBF
            if (b < bLo || b > bHi) return -1
        }
        i += length
    }
    return end
}
