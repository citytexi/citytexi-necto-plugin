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
    var result = end
    while (result == end && i < end) {
        val lead = leadByte(bytes[i].toInt() and BYTE_MASK)
        val next = if (lead == null) INVALID else sequenceEnd(bytes, i, end, lead)
        if (lead != null && next == i + lead.length) i = next else result = next
    }
    return result
}

/**
 * Checks the sequence that starts at [start] with [lead]. Returns its end when it is complete and well-formed,
 * [start] when it is cut off by [end] after valid bytes, and [INVALID] otherwise.
 */
private fun sequenceEnd(
    bytes: ByteArray,
    start: Int,
    end: Int,
    lead: LeadByte,
): Int {
    val complete = start + lead.length
    var result = complete
    var j = 1
    while (result == complete && j < lead.length) {
        val b = if (start + j < end) bytes[start + j].toInt() and BYTE_MASK else -1
        result =
            when {
                b < 0 -> start
                j == 1 && b in lead.secondMin..lead.secondMax -> complete
                j > 1 && b in CONTINUATION_MIN..CONTINUATION_MAX -> complete
                else -> INVALID
            }
        j++
    }
    return result
}

/** RFC 3629 Table 3-7 row of a lead byte, or null when the byte cannot start a sequence. */
private fun leadByte(lead: Int): LeadByte? =
    when {
        lead < ASCII_END -> ONE_BYTE
        lead in TWO_BYTE_LEAD_MIN..TWO_BYTE_LEAD_MAX -> TWO_BYTES
        lead == LEAD_E0 -> THREE_BYTES_E0
        lead in LEAD_E1..LEAD_EC || lead in LEAD_EE..LEAD_EF -> THREE_BYTES
        lead == LEAD_ED -> THREE_BYTES_ED
        lead == LEAD_F0 -> FOUR_BYTES_F0
        lead in LEAD_F1..LEAD_F3 -> FOUR_BYTES
        lead == LEAD_F4 -> FOUR_BYTES_F4
        else -> null
    }

/** Sequence length of a lead byte and the range its second byte must be in. */
private class LeadByte(
    val length: Int,
    val secondMin: Int = CONTINUATION_MIN,
    val secondMax: Int = CONTINUATION_MAX,
)

private const val INVALID = -1
private const val BYTE_MASK = 0xFF

/** Bytes below this are ASCII: a one-byte sequence. */
private const val ASCII_END = 0x80

/** A continuation byte is `10xxxxxx`. */
private const val CONTINUATION_MIN = 0x80
private const val CONTINUATION_MAX = 0xBF

/** 0xC0 and 0xC1 would only start overlong two-byte forms. */
private const val TWO_BYTE_LEAD_MIN = 0xC2
private const val TWO_BYTE_LEAD_MAX = 0xDF
private const val LEAD_E0 = 0xE0
private const val LEAD_E1 = 0xE1
private const val LEAD_EC = 0xEC
private const val LEAD_ED = 0xED
private const val LEAD_EE = 0xEE
private const val LEAD_EF = 0xEF
private const val LEAD_F0 = 0xF0
private const val LEAD_F1 = 0xF1
private const val LEAD_F3 = 0xF3
private const val LEAD_F4 = 0xF4

/** After 0xE0, a second byte below 0xA0 would be an overlong form. */
private const val E0_SECOND_MIN = 0xA0

/** After 0xED, a second byte above 0x9F would encode a surrogate U+D800..U+DFFF. */
private const val ED_SECOND_MAX = 0x9F

/** After 0xF0, a second byte below 0x90 would be an overlong form. */
private const val F0_SECOND_MIN = 0x90

/** After 0xF4, a second byte above 0x8F would encode a code point above U+10FFFF. */
private const val F4_SECOND_MAX = 0x8F

private const val THREE_BYTE_LENGTH = 3
private const val FOUR_BYTE_LENGTH = 4

private val ONE_BYTE = LeadByte(1)
private val TWO_BYTES = LeadByte(2)
private val THREE_BYTES = LeadByte(THREE_BYTE_LENGTH)
private val THREE_BYTES_E0 = LeadByte(THREE_BYTE_LENGTH, secondMin = E0_SECOND_MIN)
private val THREE_BYTES_ED = LeadByte(THREE_BYTE_LENGTH, secondMax = ED_SECOND_MAX)
private val FOUR_BYTES = LeadByte(FOUR_BYTE_LENGTH)
private val FOUR_BYTES_F0 = LeadByte(FOUR_BYTE_LENGTH, secondMin = F0_SECOND_MIN)
private val FOUR_BYTES_F4 = LeadByte(FOUR_BYTE_LENGTH, secondMax = F4_SECOND_MAX)
