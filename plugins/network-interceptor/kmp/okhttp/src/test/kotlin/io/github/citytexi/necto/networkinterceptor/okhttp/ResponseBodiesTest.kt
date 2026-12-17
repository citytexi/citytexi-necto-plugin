package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.BODY_CAPTURE_LIMIT
import io.github.citytexi.necto.networkinterceptor.BodyPresence
import okhttp3.Headers.Companion.headersOf
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ResponseBodiesTest {
    private fun deflate(
        bytes: ByteArray,
        raw: Boolean,
    ): ByteArray =
        ByteArrayOutputStream()
            .also { out -> DeflaterOutputStream(out, Deflater(Deflater.DEFAULT_COMPRESSION, raw)).use { it.write(bytes) } }
            .toByteArray()

    @Test fun decodesGzipAndBothDeflates() {
        val text = "hello".encodeToByteArray()
        assertEquals("hello", ResponseBodies.decodeContent("gzip", gzip(text))?.decodeToString())
        assertEquals("hello", ResponseBodies.decodeContent("deflate", deflate(text, raw = false))?.decodeToString())
        assertEquals("hello", ResponseBodies.decodeContent("deflate", deflate(text, raw = true))?.decodeToString())
    }

    @Test fun brokenGzipIsNull() {
        assertNull(ResponseBodies.decodeContent("gzip", "plain".encodeToByteArray()))
    }

    @Test fun gzipBombStopsAtLimit() {
        val decoded = assertNotNull(ResponseBodies.decodeContent("gzip", gzip(ByteArray(50_000_000))))
        assertEquals(BODY_CAPTURE_LIMIT + 1, decoded.size)
    }

    @Test fun presence() {
        assertEquals(BodyPresence.STREAMING, ResponseBodies.presence(101, headersOf()))
        assertEquals(BodyPresence.STREAMING, ResponseBodies.presence(200, headersOf("Content-Type", "text/event-stream; charset=utf-8")))
        assertEquals(BodyPresence.NOT_READABLE, ResponseBodies.presence(200, headersOf("Content-Encoding", "br")))
        assertEquals(BodyPresence.READABLE, ResponseBodies.presence(200, headersOf("Content-Encoding", "identity")))
        assertEquals(BodyPresence.READABLE, ResponseBodies.presence(200, headersOf("Content-Encoding", "gzip")))
    }
}
