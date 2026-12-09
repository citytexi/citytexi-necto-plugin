package io.github.citytexi.necto.networkinterceptor.ktor

import io.github.citytexi.necto.networkinterceptor.BODY_CAPTURE_LIMIT
import io.github.citytexi.necto.networkinterceptor.BodyChoice
import io.github.citytexi.necto.networkinterceptor.BodyPresence
import io.github.citytexi.necto.networkinterceptor.CallOutcome
import io.github.citytexi.necto.networkinterceptor.Header
import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorCore
import io.github.citytexi.necto.networkinterceptor.PASS_THROUGH_HEADER
import io.github.citytexi.necto.networkinterceptor.RequestDecision
import io.github.citytexi.necto.networkinterceptor.RequestHead
import io.github.citytexi.necto.networkinterceptor.RequestStep
import io.github.citytexi.necto.networkinterceptor.ResponseDecision
import io.github.citytexi.necto.networkinterceptor.ResponseHead
import io.github.citytexi.necto.networkinterceptor.ResponseStep
import io.github.citytexi.necto.networkinterceptor.normalizeUrl
import io.ktor.client.HttpClient
import io.ktor.client.call.HttpClientCall
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.utils.EmptyContent
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.OutgoingContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext

/** One call through the plugin: drives the core's adapter functions in order (contract section 8). */
internal class KtorCall(
    private val core: NetworkInterceptorCore,
    private val client: HttpClient,
    private val marksCalls: Boolean,
    private val callId: String,
    /** Runs the rest of the request pipeline (`HttpSend` and its interceptors) with this body. */
    private val send: suspend (OutgoingContent) -> HttpClientCall,
) {
    /**
     * How the call ended, for [run]'s `finally`. A field, not a local: Kotlin/Native 2.0.21 passed a local `var`
     * read in this `finally` as `null` on the exception path of the suspend function.
     */
    private var outcome = CallOutcome.FAILED

    /** Response stage for a response from the server. */
    private val responseStage = KtorResponseStage(core, callId)

    suspend fun run(
        request: HttpRequestBuilder,
        content: OutgoingContent,
    ): HttpClientCall {
        val context = currentCoroutineContext()
        // Writers for the request body live only while the request is sent.
        val requestJob = Job(context[Job])
        val requestScope = CoroutineScope(context + requestJob)
        try {
            val call = intercept(request, content, requestScope)
            outcome = CallOutcome.COMPLETED
            return call
        } catch (e: CancellationException) {
            outcome = CallOutcome.CANCELLED
            throw e
        } finally {
            requestJob.cancel()
            core.endCall(callId, outcome)
        }
    }

    private suspend fun intercept(
        request: HttpRequestBuilder,
        content: OutgoingContent,
        requestScope: CoroutineScope,
    ): HttpClientCall {
        val head =
            RequestHead {
                method = request.method.value
                url = normalizeUrl(request.url.buildString())
                headers = requestHeaders(request, content)
                body = presence(content)
            }
        var capture: KtorBodies.Capture? = null
        var step: RequestStep = core.beginCall(callId, head)
        if (step is RequestStep.NeedBody) {
            val captured = KtorBodies.capture(content, BODY_CAPTURE_LIMIT + 1, requestScope)
            capture = captured
            step = core.provideRequestBody(callId, KtorBodies.toCore(captured.prefix, captured.rest == null, content.contentLength))
        }
        return when (val decision = step as RequestDecision) {
            is RequestDecision.Fail -> {
                capture?.discard()
                throw aborted(decision.reason)
            }
            is RequestDecision.Respond -> {
                capture?.discard()
                respondWithMock(request, content, decision)
            }
            is RequestDecision.Proceed -> {
                val body = prepare(request, content, PreparedRequest(head, decision, capture), requestScope)
                // Redirect and retry requests copy the headers, so every engine request of this call carries it.
                if (marksCalls) request.headers[PASS_THROUGH_HEADER] = core.issuePassThroughToken(callId)
                val edited = decision.head !== head || decision.body !== BodyChoice.Unchanged
                val call = sendChecked(body, edited)
                responseStage.receive(call)
            }
        }
    }

    /** Sends [body]; see [refused] for a request the HTTP client refuses. */
    private suspend fun sendChecked(
        body: OutgoingContent,
        edited: Boolean,
    ): HttpClientCall =
        try {
            send(body)
        } catch (e: IllegalArgumentException) {
            throw refused(e, edited)
        }

    /**
     * The core checks what it can (contract section 9) but not every rule of every client, such as OkHttp's full IDNA
     * host check. A request the app made itself keeps the client's own failure; a request a rule or an edit changed
     * fails like any network failure instead (an IOException).
     */
    private fun refused(
        e: IllegalArgumentException,
        edited: Boolean,
    ): Exception {
        if (!edited) return e
        return NetworkInterceptorAbortedException(
            "network-interceptor: the HTTP client refused the edited request: ${e.message}",
            e,
        )
    }

    /** Puts the decided head on [request] and returns the body to send (contract section 8 `proceed`). */
    private fun prepare(
        request: HttpRequestBuilder,
        content: OutgoingContent,
        prepared: PreparedRequest,
        requestScope: CoroutineScope,
    ): OutgoingContent {
        val decision = prepared.decision
        val capture = prepared.capture
        val headChanged = decision.head !== prepared.original
        val meta = if (headChanged) applyHead(request, decision.head) else BodyMeta(content.contentType, content.headers)
        val body: OutgoingContent =
            when (val choice = decision.body) {
                BodyChoice.Unchanged ->
                    when {
                        capture != null -> KtorCalls.forwardRequest(content, capture, meta, requestScope)
                        headChanged &&
                            !KtorBodies.isEmpty(
                                content,
                            ) &&
                            !KtorBodies.isStreaming(content) -> KtorCalls.withMeta(content, meta)
                        else -> content
                    }
                is BodyChoice.Replaced -> {
                    capture?.discard()
                    KtorCalls.replacedRequest(choice.bytes, meta)
                }
                BodyChoice.None -> {
                    capture?.discard()
                    EmptyContent
                }
            }
        return body
    }

    /** Sets method, URL and headers from [head]; returns the content-level part of the headers for the body. */
    private fun applyHead(
        request: HttpRequestBuilder,
        head: RequestHead,
    ): BodyMeta {
        request.method = HttpMethod.parse(head.method)
        applyUrl(request, head.url)
        request.headers.clear()
        var contentType: ContentType? = null
        val contentHeaders =
            Headers.build {
                for (header in head.headers) {
                    when (header.name.lowercase()) {
                        !in KtorHeaders.CONTENT_HEADERS -> request.headers.append(header.name, header.value)
                        HttpHeaders.ContentType.lowercase() -> {
                            val parsed = KtorHeaders.parseContentType(header.value)
                            if (parsed != null) {
                                contentType = parsed
                            } else {
                                // Passes the core's header check but is not a media type Ktor can parse ("json"). Sent
                                // as given: engines take a content header when the body has no parsed content type.
                                append(header.name, header.value)
                                core.logger.log(
                                    InterceptorLogger.Level.WARN,
                                    "network-interceptor: Content-Type \"${header.value}\" " +
                                        "is not a media type Ktor can parse; sending it as given",
                                )
                            }
                        }
                        HttpHeaders.ContentLength.lowercase() -> Unit // Ktor sets it from the body.
                        else -> append(header.name, header.value)
                    }
                }
            }
        return BodyMeta(contentType, contentHeaders)
    }

    private suspend fun respondWithMock(
        request: HttpRequestBuilder,
        content: OutgoingContent,
        decision: RequestDecision.Respond,
    ): HttpClientCall {
        val mockBytes = decision.bytes
        val head =
            ResponseHead {
                status = decision.status
                headers = decision.headers
                body = if (mockBytes == null) BodyPresence.NONE else BodyPresence.READABLE
            }
        var step: ResponseStep = core.receiveResponse(callId, head)
        if (step is ResponseStep.NeedBody) {
            val bytes = mockBytes ?: ByteArray(0)
            step = core.provideResponseBody(callId, KtorBodies.toCore(bytes, true, null))
        }
        return when (val result = step as ResponseDecision) {
            is ResponseDecision.Fail -> throw aborted(result.reason)
            is ResponseDecision.Deliver -> {
                val (headers, bytes) =
                    when (val choice = result.body) {
                        BodyChoice.Unchanged -> result.head.headers to (mockBytes ?: ByteArray(0))
                        is BodyChoice.Replaced -> KtorHeaders.replacedHeaders(result.head.headers, choice.bytes.size) to choice.bytes
                        BodyChoice.None -> result.head.headers to ByteArray(0)
                    }
                KtorCalls.mockCall(
                    client,
                    request,
                    content,
                    MockResponseParts(result.head.status, KtorHeaders.toHeaders(headers), bytes),
                )
            }
        }
    }

    private fun presence(content: OutgoingContent): BodyPresence =
        when {
            KtorBodies.isEmpty(content) -> BodyPresence.NONE
            KtorBodies.isStreaming(content) -> BodyPresence.STREAMING
            else -> BodyPresence.READABLE
        }

    /** The headers the app set: request headers, then the body's own headers and content type (contract section 6). */
    private fun requestHeaders(
        request: HttpRequestBuilder,
        content: OutgoingContent,
    ): List<Header> {
        val headers = ArrayList<Header>()
        request.headers.entries().forEach { (name, values) -> values.forEach { headers += KtorHeaders.header(name, it) } }
        content.headers.entries().forEach { (name, values) -> values.forEach { headers += KtorHeaders.header(name, it) } }
        val contentType = content.contentType
        if (contentType != null && headers.none { it.name.equals(HttpHeaders.ContentType, ignoreCase = true) }) {
            headers += KtorHeaders.header(HttpHeaders.ContentType, contentType.toString())
        }
        return headers
    }
}
