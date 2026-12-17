package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.BODY_CAPTURE_LIMIT
import io.github.citytexi.necto.networkinterceptor.BodyPresence
import okhttp3.MediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A body of [size] bytes that counts how many bytes it was asked to write; [length] is its reported length. */
internal class CountingBody(
    private val size: Int,
    private val length: Long = size.toLong(),
    private val oneShot: Boolean = false,
) : RequestBody() {
    @Volatile var written = 0L

    @Volatile var writes = 0

    override fun contentType(): MediaType? = null

    override fun contentLength(): Long = length

    override fun isOneShot(): Boolean = oneShot

    override fun writeTo(sink: BufferedSink) {
        writes++
        val chunk = ByteArray(1024) { 'a'.code.toByte() }
        var left = size
        while (left > 0) {
            val n = minOf(left, chunk.size)
            sink.write(chunk, 0, n)
            written += n
            left -= n
        }
    }
}

class RequestBodiesTest {
    @Test fun presence() {
        assertEquals(BodyPresence.NONE, RequestBodies.presence(null))
        assertEquals(BodyPresence.READABLE, RequestBodies.presence("a".toRequestBody()))
        assertEquals(BodyPresence.READABLE, RequestBodies.presence(ByteArray(0).toRequestBody()))
        assertEquals(BodyPresence.STREAMING, RequestBodies.presence(CountingBody(1, oneShot = true)))
    }

    @Test fun captureWholeBody() {
        val body = RequestBodies.capture("hello".toRequestBody())
        assertEquals("hello", body.bytes.decodeToString())
        assertFalse(body.isTruncated)
        assertEquals(5, body.byteCount)
    }

    @Test fun captureStopsAfterLimit() {
        val source = CountingBody(10_000_000)
        val body = RequestBodies.capture(source)
        assertTrue(body.isTruncated)
        assertEquals(BODY_CAPTURE_LIMIT, body.bytes.size)
        assertEquals(10_000_000, body.byteCount)
        assertTrue(source.written < 2L * BODY_CAPTURE_LIMIT, "wrote ${source.written} bytes")
    }

    @Test fun captureUnknownLengthCountsReadBytes() {
        val body = RequestBodies.capture(CountingBody(600_000, length = -1))
        assertTrue(body.isTruncated)
        assertEquals(BODY_CAPTURE_LIMIT + 1L, body.byteCount)
    }

    @Test fun captureExactlyAtLimitIsWhole() {
        val body = RequestBodies.capture(CountingBody(BODY_CAPTURE_LIMIT))
        assertFalse(body.isTruncated)
        assertEquals(BODY_CAPTURE_LIMIT, body.bytes.size)
    }

    @Test fun bodyForMethod() {
        assertEquals(0, assertNotNull(RequestBodies.bodyForMethod("POST", null)).contentLength())
        assertNull(RequestBodies.bodyForMethod("GET", null))
    }
}
