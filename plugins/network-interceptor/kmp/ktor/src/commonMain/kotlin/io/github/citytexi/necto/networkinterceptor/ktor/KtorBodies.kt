package io.github.citytexi.necto.networkinterceptor.ktor

import io.github.citytexi.necto.networkinterceptor.BODY_CAPTURE_LIMIT
import io.github.citytexi.necto.networkinterceptor.CapturedBody
import io.ktor.client.HttpClient
import io.ktor.client.call.HttpClientCall
import io.ktor.client.request.HttpRequest
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.InternalAPI
import io.ktor.utils.io.copyTo
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writer
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlin.coroutines.CoroutineContext

/**
 * Body buffering and call building for the Ktor plugin. Every use of Ktor's internal API (`@InternalAPI`)
 * in this module lives in this file, so a Ktor update that changes it touches one place.
 */
internal object KtorBodies {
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
        bytesOf(content)?.let { return Capture(it, null) }
        val channel = open(content, scope) ?: return Capture(ByteArray(0), null)
        return capture(channel, limit)
    }

    /** Reads [channel] up to [limit] bytes. */
    suspend fun capture(
        channel: ByteReadChannel,
        limit: Int,
    ): Capture {
        var buffer = ByteArray(minOf(limit, 8192))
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

    /**
     * The request body to send for `unchanged` after a capture: the first read gives the captured prefix and the
     * rest of the original stream; a later read (a retry inside the send chain) opens the original content again.
     */
    fun forwardRequest(
        original: OutgoingContent,
        capture: Capture,
        meta: BodyMeta,
        scope: CoroutineScope,
    ): OutgoingContent {
        if (capture.rest == null) return BytesContent(capture.prefix, meta)
        return ForwardingContent(original, capture, meta, scope)
    }

    fun replacedRequest(
        bytes: ByteArray,
        meta: BodyMeta,
    ): OutgoingContent = BytesContent(bytes, meta)

    /**
     * [original] with the content type and content headers of a changed request head. A bytes body becomes a new
     * bytes body, not a wrapper: engines unwrap a [OutgoingContent.ContentWrapper] and the OkHttp engine then takes
     * the media type of the wrapped body, which would undo an edited `Content-Type`.
     */
    fun withMeta(
        original: OutgoingContent,
        meta: BodyMeta,
    ): OutgoingContent = bytesOf(original)?.let { BytesContent(it, meta) } ?: MetaContent(original, meta)

    /** The response body as the engine gave it, before the receive pipeline decodes anything. */
    @OptIn(InternalAPI::class)
    fun rawContent(response: HttpResponse): ByteReadChannel = response.rawContent

    /** A call whose response replaces [origin]'s status, headers and body; the request stays [origin]'s. */
    fun replaceResponse(
        origin: HttpClientCall,
        status: Int,
        headers: Headers,
        body: ByteReadChannel,
    ): HttpClientCall = ReplacedCall(origin.client, origin, HttpStatusCode.fromValue(status), headers, body)

    /** A call answered without the server (`mock`). */
    @OptIn(InternalAPI::class)
    fun mockCall(
        client: HttpClient,
        request: HttpRequestBuilder,
        content: OutgoingContent,
        status: Int,
        headers: Headers,
        body: ByteArray,
    ): HttpClientCall {
        request.setBody(content)
        val requestData = request.build()
        val callContext: CoroutineContext = client.coroutineContext + Job(requestData.executionContext) + CoroutineName("call-context")
        val responseData =
            HttpResponseData(
                statusCode = HttpStatusCode.fromValue(status),
                requestTime = GMTDate(),
                headers = headers,
                version = HttpProtocolVersion.HTTP_1_1,
                body = ByteReadChannel(body),
                callContext = callContext,
            )
        return HttpClientCall(client, requestData, responseData)
    }

    private fun bytesOf(content: OutgoingContent): ByteArray? =
        when (content) {
            is OutgoingContent.ContentWrapper -> bytesOf(content.delegate())
            is OutgoingContent.ByteArrayContent -> content.bytes()
            else -> null
        }

    private fun open(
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

    private class BytesContent(
        private val bytes: ByteArray,
        private val meta: BodyMeta,
    ) : OutgoingContent.ByteArrayContent() {
        override val contentType: ContentType? get() = meta.contentType
        override val contentLength: Long get() = bytes.size.toLong()
        override val headers: Headers get() = meta.headers

        override fun bytes(): ByteArray = bytes
    }

    private class ForwardingContent(
        private val original: OutgoingContent,
        capture: Capture,
        private val meta: BodyMeta,
        private val scope: CoroutineScope,
    ) : OutgoingContent.ReadChannelContent() {
        private var first: Capture? = capture

        override val contentType: ContentType? get() = meta.contentType
        override val contentLength: Long? get() = original.contentLength
        override val headers: Headers get() = meta.headers

        override fun readFrom(): ByteReadChannel {
            val capture = first
            first = null
            return if (capture != null) concat(capture, scope) else open(original, scope) ?: ByteReadChannel.Empty
        }
    }

    private class MetaContent(
        private val original: OutgoingContent,
        private val meta: BodyMeta,
    ) : OutgoingContent.ContentWrapper(original) {
        override val contentType: ContentType? get() = meta.contentType
        override val headers: Headers get() = meta.headers

        override fun copy(delegate: OutgoingContent): OutgoingContent.ContentWrapper = MetaContent(delegate, meta)
    }

    private class ReplacedCall(
        client: HttpClient,
        origin: HttpClientCall,
        status: HttpStatusCode,
        headers: Headers,
        body: ByteReadChannel,
    ) : HttpClientCall(client) {
        init {
            request = DelegatingRequest(this, origin.request)
            response = ReplacedResponse(this, origin.response, status, headers, body)
        }
    }

    private class DelegatingRequest(
        override val call: HttpClientCall,
        origin: HttpRequest,
    ) : HttpRequest by origin

    @OptIn(InternalAPI::class)
    private class ReplacedResponse(
        override val call: HttpClientCall,
        origin: HttpResponse,
        override val status: HttpStatusCode,
        override val headers: Headers,
        override val rawContent: ByteReadChannel,
    ) : HttpResponse() {
        override val coroutineContext: CoroutineContext = origin.coroutineContext
        override val version: HttpProtocolVersion = origin.version
        override val requestTime: GMTDate = origin.requestTime
        override val responseTime: GMTDate = origin.responseTime
    }
}

/** The content type and content-level headers a request body carries. */
internal class BodyMeta(
    val contentType: ContentType?,
    val headers: Headers,
)
