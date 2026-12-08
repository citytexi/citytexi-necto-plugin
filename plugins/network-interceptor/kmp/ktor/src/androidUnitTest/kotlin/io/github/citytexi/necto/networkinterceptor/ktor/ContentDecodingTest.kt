package io.github.citytexi.necto.networkinterceptor.ktor

import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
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
        val raw = ByteArrayOutputStream().also { out ->
            DeflaterOutputStream(out, Deflater(Deflater.DEFAULT_COMPRESSION, true)).use { it.write(plain) }
        }.toByteArray()
        assertContentEquals(plain, decodeContent("deflate", raw))
    }

    @Test fun unsupportedOrInvalidIsNull() {
        assertNull(decodeContent("br", plain))
        assertNull(decodeContent("gzip", plain))
    }
}
