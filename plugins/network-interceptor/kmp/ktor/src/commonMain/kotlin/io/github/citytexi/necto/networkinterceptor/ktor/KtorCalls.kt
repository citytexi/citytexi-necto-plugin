package io.github.citytexi.necto.networkinterceptor.ktor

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
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlin.coroutines.CoroutineContext

/**
 * Call building and content replacement for the Ktor plugin. Every use of Ktor's internal API (`@InternalAPI`)
 * in this module lives in this file, so a Ktor update that changes it touches one place.
 */
internal object KtorCalls {
    /**
     * The request body to send for `unchanged` after a capture: the first read gives the captured prefix and the
     * rest of the original stream; a later read (a retry inside the send chain) opens the original content again.
     */
    fun forwardRequest(
        original: OutgoingContent,
        capture: KtorBodies.Capture,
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
    ): OutgoingContent = KtorBodies.bytesOf(original)?.let { BytesContent(it, meta) } ?: MetaContent(original, meta)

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
        parts: MockResponseParts,
    ): HttpClientCall {
        request.setBody(content)
        val requestData = request.build()
        val callContext: CoroutineContext = client.coroutineContext + Job(requestData.executionContext) + CoroutineName("call-context")
        val responseData =
            HttpResponseData(
                statusCode = HttpStatusCode.fromValue(parts.status),
                requestTime = GMTDate(),
                headers = parts.headers,
                version = HttpProtocolVersion.HTTP_1_1,
                body = ByteReadChannel(parts.body),
                callContext = callContext,
            )
        return HttpClientCall(client, requestData, responseData)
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
        capture: KtorBodies.Capture,
        private val meta: BodyMeta,
        private val scope: CoroutineScope,
    ) : OutgoingContent.ReadChannelContent() {
        private var first: KtorBodies.Capture? = capture

        override val contentType: ContentType? get() = meta.contentType
        override val contentLength: Long? get() = original.contentLength
        override val headers: Headers get() = meta.headers

        override fun readFrom(): ByteReadChannel {
            val capture = first
            first = null
            return if (capture != null) {
                KtorBodies.concat(capture, scope)
            } else {
                KtorBodies.open(original, scope) ?: ByteReadChannel.Empty
            }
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
