package io.github.citytexi.necto.networkinterceptor.ktor

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

internal actual fun supportsContentEncoding(encoding: String): Boolean = when (encoding.lowercase()) {
    "gzip", "x-gzip", "deflate" -> true
    else -> false
}

internal actual fun decodeContent(encoding: String, bytes: ByteArray): ByteArray? = when (encoding.lowercase()) {
    "gzip", "x-gzip" -> inflate { GZIPInputStream(ByteArrayInputStream(bytes)) }
    // HTTP "deflate" is zlib-wrapped (RFC 9110 8.4.1.2); some servers send raw deflate, so that is tried next.
    "deflate" -> inflate { InflaterInputStream(ByteArrayInputStream(bytes), Inflater()) }
        ?: inflate { InflaterInputStream(ByteArrayInputStream(bytes), Inflater(true)) }
    else -> null
}

private inline fun inflate(open: () -> InputStream): ByteArray? = try {
    open().use { input ->
        val out = ByteArrayOutputStream()
        input.copyTo(out)
        out.toByteArray()
    }
} catch (e: IOException) {
    // Includes ZipException and EOFException: the bytes are not valid for this encoding.
    null
}
