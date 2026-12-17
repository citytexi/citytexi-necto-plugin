package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.BODY_CAPTURE_LIMIT
import io.github.citytexi.necto.networkinterceptor.BodyPresence
import io.github.citytexi.necto.networkinterceptor.CapturedBody
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okio.Buffer
import okio.GzipSource
import okio.InflaterSource
import okio.Source
import java.io.IOException
import java.util.zip.Inflater

/** Response body handling (contract sections 4 and 7). */
internal object ResponseBodies {
    /** HTTP 101 Switching Protocols: the connection becomes a stream. */
    private const val SWITCHING_PROTOCOLS = 101

    /**
     * Decoded output past this many bytes is not read: the core gets at most [BODY_CAPTURE_LIMIT] bytes anyway, and the
     * one extra byte marks the body truncated. Without the cap a small, highly compressed body could inflate to
     * hundreds of MB.
     */
    private const val DECODE_LIMIT = BODY_CAPTURE_LIMIT + 1L

    private const val READ_SIZE = 8192L

    /** The `Content-Encoding` of [headers] that is not `identity`, or `null`. */
    fun encoding(headers: Headers): String? =
        headers[OkHttpHeaders.CONTENT_ENCODING]
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.equals("identity", ignoreCase = true) }

    /**
     * How the body of a response with [code] and [headers] can be read. [duplexRequest] is whether the request that got
     * it had a duplex body: the response of such a call streams while the request still sends, so it is never read
     * ahead.
     */
    fun presence(
        code: Int,
        headers: Headers,
        duplexRequest: Boolean,
    ): BodyPresence {
        val mediaType = headers[OkHttpHeaders.CONTENT_TYPE]?.toMediaTypeOrNull()
        val encoding = encoding(headers)
        return when {
            duplexRequest -> BodyPresence.STREAMING
            code == SWITCHING_PROTOCOLS -> BodyPresence.STREAMING
            mediaType?.type == "text" && mediaType.subtype == "event-stream" -> BodyPresence.STREAMING
            encoding != null && !supportsContentEncoding(encoding) -> BodyPresence.NOT_READABLE
            else -> BodyPresence.READABLE
        }
    }

    fun supportsContentEncoding(encoding: String): Boolean =
        when (encoding.lowercase()) {
            "gzip", "x-gzip", "deflate" -> true
            else -> false
        }

    /** [bytes] decoded from [encoding], at most [DECODE_LIMIT] bytes; `null` when they do not decode. */
    fun decodeContent(
        encoding: String,
        bytes: ByteArray,
    ): ByteArray? =
        when (encoding.lowercase()) {
            "gzip", "x-gzip" -> readDecoded(GzipSource(Buffer().write(bytes)))
            // HTTP "deflate" is zlib-wrapped (RFC 9110 8.4.1.2); some servers send raw deflate, so that is tried next.
            "deflate" ->
                readDecoded(InflaterSource(Buffer().write(bytes), Inflater()))
                    ?: readDecoded(InflaterSource(Buffer().write(bytes), Inflater(true)))
            else -> null
        }

    /**
     * The core's view of [bytes], the first bytes of a body ([isWhole] when that is all of it). [knownLength] is the
     * whole body's size when known.
     */
    fun toCore(
        bytes: ByteArray,
        isWhole: Boolean,
        knownLength: Long?,
    ): CapturedBody {
        val truncated = !isWhole || bytes.size > BODY_CAPTURE_LIMIT
        if (!truncated) return CapturedBody { this.bytes = bytes }
        val preview = if (bytes.size > BODY_CAPTURE_LIMIT) bytes.copyOf(BODY_CAPTURE_LIMIT) else bytes
        val count = maxOf(knownLength ?: 0L, bytes.size.toLong(), preview.size + 1L)
        return CapturedBody {
            this.bytes = preview
            byteCount = count
            isTruncated = true
        }
    }

    /** Reads [source] until it ends or [DECODE_LIMIT] bytes are read; `null` when the bytes are not valid for it. */
    private fun readDecoded(source: Source): ByteArray? =
        try {
            source.use(::readUpToLimit)
        } catch (_: IOException) {
            // Includes EOFException and the DataFormatException okio wraps: the bytes are not valid for this encoding.
            null
        }

    private fun readUpToLimit(source: Source): ByteArray {
        val out = Buffer()
        while (out.size < DECODE_LIMIT && source.read(out, minOf(READ_SIZE, DECODE_LIMIT - out.size)) >= 0) {
            // Reads until the source ends or the limit is reached.
        }
        return out.readByteArray(minOf(out.size, DECODE_LIMIT))
    }
}
