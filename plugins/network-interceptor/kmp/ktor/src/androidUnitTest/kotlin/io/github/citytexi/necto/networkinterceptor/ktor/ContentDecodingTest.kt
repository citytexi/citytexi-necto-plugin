package io.github.citytexi.necto.networkinterceptor.ktor

import io.github.citytexi.necto.networkinterceptor.BODY_CAPTURE_LIMIT
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.Inflater
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContentDecodingTest {
    private val plain = """{"a":1}""".encodeToByteArray()

    @Test fun supportedEncodings() {
        for (encoding in listOf("gzip", "x-gzip", "deflate", "GZIP", "Deflate")) assertTrue(supportsContentEncoding(encoding), encoding)
        for (encoding in listOf("br", "zstd", "compress", "gzip, br", "")) assertFalse(supportsContentEncoding(encoding), encoding)
    }

    @Test fun decodesGzip() {
        val gz = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(plain) } }.toByteArray()
        assertContentEquals(plain, decodeContent("gzip", gz))
        assertContentEquals(plain, decodeContent("x-gzip", gz))
    }

    @Test fun decodesZlibAndRawDeflate() {
        val zlib = ByteArrayOutputStream().also { out -> DeflaterOutputStream(out).use { it.write(plain) } }.toByteArray()
        assertContentEquals(plain, decodeContent("deflate", zlib))
        val raw =
            ByteArrayOutputStream()
                .also { out ->
                    DeflaterOutputStream(out, Deflater(Deflater.DEFAULT_COMPRESSION, true)).use { it.write(plain) }
                }.toByteArray()
        assertContentEquals(plain, decodeContent("deflate", raw))
    }

    /** The native zlib memory of a deflate inflater is freed at once, not left to the finalizer. */
    @Test fun deflateInflaterIsEnded() {
        val zlib = ByteArrayOutputStream().also { out -> DeflaterOutputStream(out).use { it.write(plain) } }.toByteArray()
        for (bytes in listOf(zlib, "not deflate".encodeToByteArray())) {
            val inflater = Inflater()
            inflateWith(inflater, bytes)
            // Inflater methods throw once end() has been called.
            assertFailsWith<NullPointerException> { inflater.bytesRead }
        }
    }

    @Test fun decodedOutputStopsOneByteAfterTheLimit() {
        val big = ByteArray(BODY_CAPTURE_LIMIT * 8) { 'x'.code.toByte() }
        val gz = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(big) } }.toByteArray()
        assertTrue(gz.size < BODY_CAPTURE_LIMIT)
        val decoded = decodeContent("gzip", gz)
        assertContentEquals(big.copyOf(BODY_CAPTURE_LIMIT + 1), decoded)
        val zlib = ByteArrayOutputStream().also { out -> DeflaterOutputStream(out).use { it.write(big) } }.toByteArray()
        assertEquals(BODY_CAPTURE_LIMIT + 1, decodeContent("deflate", zlib)?.size)
        // At the limit exactly, the whole body comes back.
        val exact = ByteArray(BODY_CAPTURE_LIMIT) { 'y'.code.toByte() }
        val exactGz = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(exact) } }.toByteArray()
        assertContentEquals(exact, decodeContent("gzip", exactGz))
    }

    @Test fun unsupportedOrInvalidIsNull() {
        assertNull(decodeContent("br", plain))
        assertNull(decodeContent("gzip", plain))
    }
}
