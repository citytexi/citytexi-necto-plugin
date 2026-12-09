package io.github.citytexi.necto.networkinterceptor.ktor

import io.github.citytexi.necto.networkinterceptor.BODY_CAPTURE_LIMIT
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream

internal actual fun supportsContentEncoding(encoding: String): Boolean =
    when (encoding.lowercase()) {
        "gzip", "x-gzip", "deflate" -> true
        else -> false
    }

internal actual fun decodeContent(
    encoding: String,
    bytes: ByteArray,
): ByteArray? =
    when (encoding.lowercase()) {
        "gzip", "x-gzip" -> inflate { GZIPInputStream(ByteArrayInputStream(bytes)) }
        // HTTP "deflate" is zlib-wrapped (RFC 9110 8.4.1.2); some servers send raw deflate, so that is tried next.
        "deflate" -> inflateWith(Inflater(), bytes) ?: inflateWith(Inflater(true), bytes)
        else -> null
    }

/**
 * Decoded output past this many bytes is not read: the core gets at most [BODY_CAPTURE_LIMIT] bytes anyway, and the
 * one extra byte makes `KtorBodies.toCore` mark the body truncated (`bodyTooLarge` for edits). Without the cap a
 * small, highly compressed body (a "gzip bomb") could inflate to hundreds of MB.
 */
private const val DECODE_LIMIT = BODY_CAPTURE_LIMIT + 1

/** Inflates [bytes] with [inflater], then ends it: InflaterInputStream does not end an inflater it was given. */
internal fun inflateWith(
    inflater: Inflater,
    bytes: ByteArray,
): ByteArray? =
    try {
        inflate { InflaterInputStream(ByteArrayInputStream(bytes), inflater) }
    } finally {
        inflater.end()
    }

/** The read buffer size of [readUpToLimit]. */
private const val DECODE_BUFFER_SIZE = 8192

private inline fun inflate(open: () -> InputStream): ByteArray? =
    runCatchingNonFatal { open().use(::readUpToLimit) }
        // Includes ZipException and EOFException: the bytes are not valid for this encoding.
        .getOrElse { e -> if (e is IOException) null else throw e }

/** Reads [input] until it ends or [DECODE_LIMIT] bytes are read. */
private fun readUpToLimit(input: InputStream): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(DECODE_BUFFER_SIZE)
    while (out.size() < DECODE_LIMIT) {
        val read = input.read(buffer, 0, minOf(buffer.size, DECODE_LIMIT - out.size()))
        if (read < 0) break
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}
