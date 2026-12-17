package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.BODY_CAPTURE_LIMIT
import io.github.citytexi.necto.networkinterceptor.BodyPresence
import io.github.citytexi.necto.networkinterceptor.CapturedBody
import okhttp3.MediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import okio.BufferedSink
import okio.Sink
import okio.Timeout
import okio.buffer
import java.io.IOException

/** Request body handling (contract sections 4 and 7). */
internal object RequestBodies {
    /** Methods OkHttp sends only with a body (`okhttp3.internal.http.HttpMethod.requiresRequestBody`). */
    private val METHODS_WITH_BODY = setOf("POST", "PUT", "PATCH", "PROPPATCH", "REPORT")

    fun presence(body: RequestBody?): BodyPresence =
        when {
            body == null -> BodyPresence.NONE
            body.isDuplex() || body.isOneShot() -> BodyPresence.STREAMING
            else -> BodyPresence.READABLE
        }

    /**
     * The first [BODY_CAPTURE_LIMIT] bytes of [body] for the core. Writing stops after one byte more than the limit,
     * so a large upload is not read to its end. [body] is not one-shot (that is [BodyPresence.STREAMING]), so OkHttp
     * writes it again in full when it is sent.
     */
    fun capture(body: RequestBody): CapturedBody {
        val sink = CaptureSink(BODY_CAPTURE_LIMIT + 1L)
        val buffered = sink.buffer()
        try {
            body.writeTo(buffered)
            buffered.flush()
        } catch (_: CaptureLimitReachedException) {
            // The prefix is complete.
        }
        val bytes = sink.captured.readByteArray()
        if (!sink.limitReached && bytes.size <= BODY_CAPTURE_LIMIT) return CapturedBody { this.bytes = bytes }
        val preview = bytes.copyOf(minOf(bytes.size, BODY_CAPTURE_LIMIT))
        val count = maxOf(body.contentLength(), bytes.size.toLong(), preview.size + 1L)
        return CapturedBody {
            this.bytes = preview
            byteCount = count
            isTruncated = true
        }
    }

    /** [body] with [type] as its media type, written as is. OkHttp sets `Content-Type` from the body's media type. */
    fun withMediaType(
        body: RequestBody,
        type: MediaType?,
    ): RequestBody = MediaTypeBody(body, type)

    /** [body], or an empty body when [method] needs one: OkHttp refuses `POST` and the like without a body. */
    fun bodyForMethod(
        method: String,
        body: RequestBody?,
    ): RequestBody? = if (body == null && method in METHODS_WITH_BODY) ByteArray(0).toRequestBody(null) else body

    /** Thrown by [CaptureSink] to stop a body's `writeTo` once enough bytes are captured. */
    private class CaptureLimitReachedException : IOException("capture limit reached")

    private class CaptureSink(
        private val limit: Long,
    ) : Sink {
        val captured = Buffer()
        var limitReached = false
            private set

        override fun write(
            source: Buffer,
            byteCount: Long,
        ) {
            val take = minOf(byteCount, limit - captured.size)
            source.read(captured, take)
            source.skip(byteCount - take)
            if (captured.size >= limit) {
                limitReached = true
                throw CaptureLimitReachedException()
            }
        }

        override fun flush() = Unit

        override fun timeout(): Timeout = Timeout.NONE

        override fun close() = Unit
    }

    private class MediaTypeBody(
        private val delegate: RequestBody,
        private val type: MediaType?,
    ) : RequestBody() {
        override fun contentType(): MediaType? = type

        override fun contentLength(): Long = delegate.contentLength()

        override fun isOneShot(): Boolean = delegate.isOneShot()

        override fun isDuplex(): Boolean = delegate.isDuplex()

        override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
    }
}
