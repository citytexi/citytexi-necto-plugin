package io.github.citytexi.necto.networkinterceptor.ktor

import io.github.citytexi.necto.networkinterceptor.BODY_CAPTURE_LIMIT
import io.github.citytexi.necto.networkinterceptor.CapturedBody
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.content.OutgoingContent
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.copyTo
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writer
import kotlinx.coroutines.CoroutineScope

/**
 * Body buffering for the Ktor plugin: reads request and response bodies up to a limit for the core. Building calls
 * and replacing content, the part that uses Ktor's internal API, is in [KtorCalls].
 */
internal object KtorBodies {
    /** The first buffer size of [capture]; it doubles up to the limit. */
    private const val INITIAL_BUFFER_SIZE = 8192

    /**
     * The first bytes of a body, read up to a limit, and the part not read yet.
     * [rest] is `null` when [prefix] holds the whole body.
     */
    class Capture(
        val prefix: ByteArray,
        val rest: ByteReadChannel?,
    ) {
        /** Closes the part not read yet, for a body that will not be sent on. */
        fun discard() {
            rest?.cancel(null)
        }
    }

    /** Whether a request body can be read, from the kind of [OutgoingContent] (spec "Ktor 플러그인"). */
    fun isStreaming(content: OutgoingContent): Boolean =
        when (content) {
            is OutgoingContent.ContentWrapper -> isStreaming(content.delegate())
            is OutgoingContent.ProtocolUpgrade -> true
            else -> false
        }

    fun isEmpty(content: OutgoingContent): Boolean =
        when (content) {
            is OutgoingContent.ContentWrapper -> isEmpty(content.delegate())
            is OutgoingContent.NoContent -> true
            else -> false
        }

    /** Reads a request body up to [limit] bytes. A [OutgoingContent.WriteChannelContent] is written in [scope]. */
    suspend fun capture(
        content: OutgoingContent,
        limit: Int,
        scope: CoroutineScope,
    ): Capture {
        val bytes = bytesOf(content)
        if (bytes != null) return Capture(bytes, null)
        val channel = open(content, scope)
        return if (channel == null) Capture(ByteArray(0), null) else capture(channel, limit)
    }

    /** Reads [channel] up to [limit] bytes. */
    suspend fun capture(
        channel: ByteReadChannel,
        limit: Int,
    ): Capture {
        var buffer = ByteArray(minOf(limit, INITIAL_BUFFER_SIZE))
        var size = 0
        while (size < limit) {
            if (size == buffer.size) buffer = buffer.copyOf(minOf(limit, buffer.size * 2))
            val read = channel.readAvailable(buffer, size, buffer.size - size)
            if (read < 0) break
            size += read
        }
        channel.closedCause?.let { throw it }
        val whole = size < limit
        return Capture(buffer.copyOf(size), if (whole) null else channel)
    }

    /**
     * What the core gets (contract section 4 Body, section 8 `CapturedBody`): at most [BODY_CAPTURE_LIMIT] bytes.
     * [knownLength] is the whole size when the adapter knows it without reading.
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

    /** The captured prefix followed by the part not read yet: the original bytes, whole. */
    fun concat(
        capture: Capture,
        scope: CoroutineScope,
    ): ByteReadChannel {
        val rest = capture.rest ?: return ByteReadChannel(capture.prefix)
        return scope
            .writer {
                channel.writeFully(capture.prefix)
                rest.copyTo(channel)
            }.channel
    }

    /** The bytes of a bytes body (through wrappers), or `null` for any other kind. */
    fun bytesOf(content: OutgoingContent): ByteArray? =
        when (content) {
            is OutgoingContent.ContentWrapper -> bytesOf(content.delegate())
            is OutgoingContent.ByteArrayContent -> content.bytes()
            else -> null
        }

    /** A channel with [content]'s bytes; a [OutgoingContent.WriteChannelContent] is written in [scope]. */
    fun open(
        content: OutgoingContent,
        scope: CoroutineScope,
    ): ByteReadChannel? =
        when (content) {
            is OutgoingContent.ContentWrapper -> open(content.delegate(), scope)
            is OutgoingContent.ByteArrayContent -> ByteReadChannel(content.bytes())
            is OutgoingContent.ReadChannelContent -> content.readFrom()
            is OutgoingContent.WriteChannelContent -> scope.writer { content.writeTo(channel) }.channel
            is OutgoingContent.NoContent, is OutgoingContent.ProtocolUpgrade -> null
        }
}

/** The content type and content-level headers a request body carries. */
internal class BodyMeta(
    val contentType: ContentType?,
    val headers: Headers,
)
