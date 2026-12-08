package io.github.citytexi.necto.networkinterceptor

import io.github.citytexi.necto.networkinterceptor.internal.bodyUnavailable
import io.github.citytexi.necto.networkinterceptor.internal.eventBody
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalEncodingApi::class)
class EventBodyTest {
    private fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

    private fun ascii(count: Int): ByteArray = ByteArray(count) { 'a'.code.toByte() }

    private fun body(captured: CapturedBody) = eventBody(captured)

    private fun str(
        obj: kotlinx.serialization.json.JsonObject,
        key: String,
    ): String = (obj[key] as kotlinx.serialization.json.JsonPrimitive).content

    @Test
    fun validUtf8IsUtf8() {
        val text = "안녕 €😀"
        val out = body(capturedBytes(text.encodeToByteArray(), 17L, false))
        assertEquals("utf8", str(out, "encoding"))
        assertEquals(text, str(out, "data"))
        assertEquals(17L, (out["byteCount"] as kotlinx.serialization.json.JsonPrimitive).content.toLong())
        assertEquals("false", str(out, "isTruncated"))
    }

    @Test
    fun invalidUtf8IsBase64() {
        val raw = bytes(0xFF, 0x00, 0x41)
        val out = body(capturedBytes(raw, 3L, false))
        assertEquals("base64", str(out, "encoding"))
        assertEquals(Base64.Default.encode(raw), str(out, "data"))
    }

    @Test
    fun strictUtf8RejectsOverlongSurrogateAndTooLarge() {
        val invalid =
            listOf(
                bytes(0xC0, 0xAF), // overlong '/'
                bytes(0xE0, 0x80, 0xAF), // overlong
                bytes(0xED, 0xA0, 0x80), // U+D800 surrogate
                bytes(0xED, 0xBF, 0xBF), // U+DFFF surrogate
                bytes(0xF4, 0x90, 0x80, 0x80), // above U+10FFFF
                bytes(0xF5, 0x80, 0x80, 0x80),
                bytes(0x80), // stray continuation
            )
        for (raw in invalid) {
            assertEquals("base64", str(body(capturedBytes(raw, raw.size.toLong(), false)), "encoding"), raw.toList().toString())
        }
    }

    @Test
    fun strictUtf8AcceptsBoundaryCodePoints() {
        val valid =
            listOf(
                bytes(0xED, 0x9F, 0xBF), // U+D7FF
                bytes(0xEE, 0x80, 0x80), // U+E000
                bytes(0xF4, 0x8F, 0xBF, 0xBF), // U+10FFFF
                bytes(0xF0, 0x90, 0x80, 0x80), // U+10000
            )
        for (raw in valid) {
            assertEquals("utf8", str(body(capturedBytes(raw, raw.size.toLong(), false)), "encoding"), raw.toList().toString())
        }
    }

    @Test
    fun emptyBodyIsUtf8WithZeroBytes() {
        val out = body(capturedBytes(ByteArray(0), 0L, false))
        assertEquals("utf8", str(out, "encoding"))
        assertEquals("", str(out, "data"))
        assertEquals(0L, (out["byteCount"] as kotlinx.serialization.json.JsonPrimitive).content.toLong())
    }

    @Test
    fun truncatedTailInsideMultibyteCharDropsToUtf8() {
        val raw = ascii(524_286) + bytes(0xE2, 0x82) // '€' is E2 82 AC; cut after 2 bytes
        val out = body(capturedBytes(raw, 600_000L, true))
        assertEquals("utf8", str(out, "encoding"))
        assertEquals(524_286, str(out, "data").length)
        assertEquals("true", str(out, "isTruncated"))
        assertEquals(600_000L, (out["byteCount"] as kotlinx.serialization.json.JsonPrimitive).content.toLong())
    }

    @Test
    fun truncatedInvalidEvenAfterDropIsBase64OfAllBytes() {
        val raw = ascii(524_286) + bytes(0x80, 0xE2) // stray continuation before the incomplete lead
        val out = body(capturedBytes(raw, 524_289L, true))
        assertEquals("base64", str(out, "encoding"))
        assertEquals(Base64.Default.encode(raw), str(out, "data"))
        assertEquals(524_288, Base64.Default.decode(str(out, "data")).size)
        assertEquals("true", str(out, "isTruncated"))
    }

    @Test
    fun nonTruncatedIncompleteTailIsBase64() {
        val raw = ascii(10) + bytes(0xE2, 0x82)
        assertEquals("base64", str(body(capturedBytes(raw, raw.size.toLong(), false)), "encoding"))
    }

    @Test
    fun bodyUnavailableMapsPresence() {
        assertEquals("streamingBody", bodyUnavailable(BodyPresence.STREAMING))
        assertEquals("notReadable", bodyUnavailable(BodyPresence.NOT_READABLE))
        assertNull(bodyUnavailable(BodyPresence.READABLE))
        assertNull(bodyUnavailable(BodyPresence.NONE))
    }
}
