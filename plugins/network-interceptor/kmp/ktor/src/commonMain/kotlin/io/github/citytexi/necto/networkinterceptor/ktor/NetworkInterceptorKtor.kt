package io.github.citytexi.necto.networkinterceptor.ktor

import io.github.citytexi.necto.networkinterceptor.AbortReason
import io.github.citytexi.necto.networkinterceptor.BODY_CAPTURE_LIMIT
import io.github.citytexi.necto.networkinterceptor.BodyChoice
import io.github.citytexi.necto.networkinterceptor.BodyPresence
import io.github.citytexi.necto.networkinterceptor.CallOutcome
import io.github.citytexi.necto.networkinterceptor.CapturedBody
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
import io.ktor.client.call.save
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.RedirectResponseException
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.plugins.api.ClientPlugin
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.HttpRequestPipeline
import io.ktor.client.statement.bodyAsText
import io.ktor.client.utils.EmptyContent
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.content.OutgoingContent
import io.ktor.http.takeFrom
import io.ktor.util.pipeline.PipelinePhase
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.charsets.MalformedInputException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlin.random.Random

public class NetworkInterceptorKtorConfig {
    /** The interceptor core. `null` (for example in a release build) makes the plugin do nothing. */
    public var core: NetworkInterceptorCore? = null
}

/**
 * Applies network-interceptor rules to the calls of an [HttpClient] (contract sections 6-8).
 *
 * ```
 * HttpClient(engine) { install(NetworkInterceptorKtor) { core = interceptorCore } }
 * ```
 *
 * The plugin works in its own request pipeline phase just before `HttpRequestPipeline.Send`, outside every
 * `HttpSend` interceptor (contract section 6 "호출 단위"). Redirects (`HttpRedirect`), retries
 * (`HttpRequestRetry`) and other re-sends happen inside one call whatever the install order: rules match the
 * request the app made once, and response rules apply to the final response the app gets.
 *
 * `expectSuccess`: the chain inside runs with `expectSuccess = false`, so an error response from the server
 * still goes through the response rules. If the app's request expects success and the response the app gets
 * (from the server, a rule or a mock) has a status of 300 or more, the plugin throws Ktor's own
 * `RedirectResponseException`, `ClientRequestException`, `ServerResponseException` or `ResponseException`, as
 * Ktor's default validation does. Limitation: custom `HttpResponseValidator { validateResponse { … } }` handlers
 * still run inside the chain, on the server's response before response rules apply; they do not see mocked or
 * modified responses.
 */
public val NetworkInterceptorKtor: ClientPlugin<NetworkInterceptorKtorConfig> =
    createClientPlugin("NetworkInterceptor", ::NetworkInterceptorKtorConfig) {
        val core = pluginConfig.core ?: return@createClientPlugin
        val marksCalls = engineHasInnerAdapter(client.engine)
        val client = client
        val phase = PipelinePhase("NetworkInterceptor")
        client.requestPipeline.insertPhaseBefore(HttpRequestPipeline.Send, phase)
        client.requestPipeline.intercept(phase) { subject ->
            // Not yet a body: HttpSend reports the missing transformation.
            val content = subject as? OutgoingContent ?: return@intercept
            val expectsSuccess = context.expectSuccess
            context.expectSuccess = false
            val call =
                try {
                    KtorCall(core, client, marksCalls, newCallId()) { body ->
                        proceedWith(body) as? HttpClientCall ?: error("network-interceptor: the send chain did not produce a call")
                    }.run(context, content)
                } finally {
                    context.expectSuccess = expectsSuccess
                }
            if (expectsSuccess) throwIfUnsuccessful(call)
            this.subject = call
            finish()
        }
    }

/**
 * Ktor's default response validation (`addDefaultResponseValidation`), applied to the response the app gets.
 * Uses the same exception types, so their messages have the same format.
 */
private suspend fun throwIfUnsuccessful(call: HttpClientCall) {
    val status = call.response.status.value
    if (status < 300) return
    val saved = call.save()
    val response = saved.response
    val text =
        try {
            response.bodyAsText()
        } catch (e: MalformedInputException) {
            "<body failed decoding>"
        }
    throw when (status) {
        in 300..399 -> RedirectResponseException(response, text)
        in 400..499 -> ClientRequestException(response, text)
        in 500..599 -> ServerResponseException(response, text)
        else -> ResponseException(response, text)
    }
}

private fun newCallId(): String {
    val bytes = Random.nextBytes(16)
    return "ktor-" + bytes.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
}

/** A response with this content type is a stream (contract section 4 `streamingBody`). */
private val EVENT_STREAM = ContentType("text", "event-stream")

/** Request headers Ktor takes from the body content, not from the request headers. */
private val CONTENT_HEADERS =
    setOf(HttpHeaders.ContentType, HttpHeaders.ContentLength, HttpHeaders.TransferEncoding, HttpHeaders.Upgrade)
        .map { it.lowercase() }
        .toSet()

/** One call through the plugin: drives the core's adapter functions in order (contract section 8). */
private class KtorCall(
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
                val body = prepare(request, content, head, decision, capture, requestScope)
                // Redirect and retry requests copy the headers, so every engine request of this call carries it.
                if (marksCalls) request.headers[PASS_THROUGH_HEADER] = core.issuePassThroughToken(callId)
                val edited = decision.head !== head || decision.body !== BodyChoice.Unchanged
                val call =
                    try {
                        send(body)
                    } catch (e: IllegalArgumentException) {
                        // The core checks what it can (contract section 9) but not every rule of every client, such as
                        // OkHttp's full IDNA host check. A request the app made itself keeps the client's own failure;
                        // a request a rule or an edit changed fails like any network failure instead (an IOException).
                        if (!edited) throw e
                        throw NetworkInterceptorAbortedException(
                            "network-interceptor: the HTTP client refused the edited request: ${e.message}",
                            e,
                        )
                    }
                receive(call)
            }
        }
    }

    /** Puts the decided head on [request] and returns the body to send (contract section 8 `proceed`). */
    private fun prepare(
        request: HttpRequestBuilder,
        content: OutgoingContent,
        original: RequestHead,
        decision: RequestDecision.Proceed,
        capture: KtorBodies.Capture?,
        requestScope: CoroutineScope,
    ): OutgoingContent {
        val headChanged = decision.head !== original
        val meta = if (headChanged) applyHead(request, decision.head) else BodyMeta(content.contentType, content.headers)
        val body: OutgoingContent =
            when (val choice = decision.body) {
                BodyChoice.Unchanged ->
                    when {
                        capture != null -> KtorBodies.forwardRequest(content, capture, meta, requestScope)
                        headChanged &&
                            !KtorBodies.isEmpty(
                                content,
                            ) &&
                            !KtorBodies.isStreaming(content) -> KtorBodies.withMeta(content, meta)
                        else -> content
                    }
                is BodyChoice.Replaced -> {
                    capture?.discard()
                    KtorBodies.replacedRequest(choice.bytes, meta)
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
                        !in CONTENT_HEADERS -> request.headers.append(header.name, header.value)
                        HttpHeaders.ContentType.lowercase() -> {
                            val parsed = parseContentType(header.value)
                            if (parsed != null) {
                                contentType = parsed
                            } else {
                                // Passes the core's header check but is not a media type Ktor can parse ("json"). Sent
                                // as given: engines take a content header when the body has no parsed content type.
                                append(header.name, header.value)
                                core.logger.log(
                                    InterceptorLogger.Level.WARN,
                                    "network-interceptor: Content-Type \"${header.value}\" is not a media type Ktor can parse; sending it as given",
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
                        is BodyChoice.Replaced -> replacedHeaders(result.head.headers, choice.bytes.size) to choice.bytes
                        BodyChoice.None -> result.head.headers to ByteArray(0)
                    }
                KtorBodies.mockCall(client, request, content, result.head.status, toHeaders(headers), bytes)
            }
        }
    }

    /** Response stage for a response from the server (contract section 8 `receiveResponse`, `deliver`). */
    private suspend fun receive(call: HttpClientCall): HttpClientCall {
        val response = call.response
        val encoding =
            response.headers[HttpHeaders.ContentEncoding]
                ?.trim()
                ?.takeIf { it.isNotEmpty() && !it.equals("identity", ignoreCase = true) }
        val head =
            ResponseHead {
                status = response.status.value
                headers = flatten(response.headers)
                body = responsePresence(call, encoding)
            }
        var capture: KtorBodies.Capture? = null
        var step: ResponseStep = core.receiveResponse(callId, head)
        if (step is ResponseStep.NeedBody) {
            val captured = KtorBodies.capture(KtorBodies.rawContent(response), BODY_CAPTURE_LIMIT + 1)
            capture = captured
            val knownLength = if (encoding == null) response.headers[HttpHeaders.ContentLength]?.toLongOrNull() else null
            val body =
                if (encoding == null) {
                    KtorBodies.toCore(captured.prefix, captured.rest == null, knownLength)
                } else {
                    decodedForCore(encoding, captured)
                }
            // A body that does not decode is not readable (contract section 7), not too large; its bytes go on as is.
            step =
                if (body !=
                    null
                ) {
                    core.provideResponseBody(callId, body)
                } else {
                    core.provideResponseBodyUnavailable(callId, BodyPresence.NOT_READABLE)
                }
        }
        return when (val result = step as ResponseDecision) {
            is ResponseDecision.Fail -> {
                capture?.discard()
                call.cancel()
                throw aborted(result.reason)
            }
            is ResponseDecision.Deliver -> deliver(call, head, result, capture)
        }
    }

    private fun deliver(
        call: HttpClientCall,
        original: ResponseHead,
        result: ResponseDecision.Deliver,
        capture: KtorBodies.Capture?,
    ): HttpClientCall {
        val choice = result.body
        if (result.head === original && choice === BodyChoice.Unchanged && capture == null) return call
        val (headers, body) =
            when (choice) {
                BodyChoice.Unchanged -> {
                    val body = if (capture != null) KtorBodies.concat(capture, call) else KtorBodies.rawContent(call.response)
                    result.head.headers to body
                }
                is BodyChoice.Replaced -> {
                    capture?.discard()
                    replacedHeaders(result.head.headers, choice.bytes.size) to ByteReadChannel(choice.bytes)
                }
                BodyChoice.None -> {
                    capture?.discard()
                    result.head.headers to ByteReadChannel.Empty
                }
            }
        return KtorBodies.replaceResponse(call, result.head.status, toHeaders(headers), body)
    }

    /**
     * The decoded body for the core, or `null` when the whole body was read but does not decode (for example a body
     * labeled `gzip` that is not gzip): the adapter cannot show it, so it is not readable. A compressed body larger
     * than the capture limit cannot be decoded from its first bytes, so the core gets an empty, truncated preview:
     * body edits then fail as `bodyTooLarge`.
     */
    private fun decodedForCore(
        encoding: String,
        capture: KtorBodies.Capture,
    ): CapturedBody? {
        if (capture.prefix.isEmpty() && capture.rest == null) return CapturedBody { bytes = ByteArray(0) }
        if (capture.rest == null) return decodeContent(encoding, capture.prefix)?.let { KtorBodies.toCore(it, true, null) }
        return CapturedBody {
            bytes = ByteArray(0)
            byteCount = capture.prefix.size.toLong()
            isTruncated = true
        }
    }

    private fun responsePresence(
        call: HttpClientCall,
        encoding: String?,
    ): BodyPresence {
        val response = call.response
        val contentType = response.headers[HttpHeaders.ContentType]?.let(::parseContentType)
        return when {
            response.status.value == 101 -> BodyPresence.STREAMING
            contentType?.match(EVENT_STREAM) == true -> BodyPresence.STREAMING
            encoding != null && !supportsContentEncoding(encoding) -> BodyPresence.NOT_READABLE
            else -> BodyPresence.READABLE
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
        request.headers.entries().forEach { (name, values) -> values.forEach { headers += header(name, it) } }
        content.headers.entries().forEach { (name, values) -> values.forEach { headers += header(name, it) } }
        val contentType = content.contentType
        if (contentType != null && headers.none { it.name.equals(HttpHeaders.ContentType, ignoreCase = true) }) {
            headers += header(HttpHeaders.ContentType, contentType.toString())
        }
        return headers
    }

    private fun aborted(reason: AbortReason): NetworkInterceptorAbortedException {
        val message = reason.message
        return NetworkInterceptorAbortedException(if (message.contains("network-interceptor")) message else "network-interceptor: $message")
    }
}

/**
 * Sets [url], a URL from a rule or a breakpoint edit, on [request].
 *
 * What is guaranteed: the core passes only absolute http or https URLs whose authority, port and host pass its
 * check (contract section 9; IPv6 literal syntax, percent-escapes, label and name lengths, RFC 3491 prohibited code
 * points). It does not apply every rule of every client: the full IDNA mapping, unassigned code points and the bidi
 * rule are not checked. So Ktor's parser can still refuse a URL here, and the engine can still refuse the request
 * later (handled where the request is sent). Either way the call fails with [NetworkInterceptorAbortedException], an
 * IOException like every other network failure, instead of letting the client's IllegalArgumentException reach the
 * app.
 */
internal fun applyUrl(
    request: HttpRequestBuilder,
    url: String,
) {
    try {
        request.url.takeFrom(url)
    } catch (e: CancellationException) {
        throw e
    } catch (e: IllegalArgumentException) {
        throw unusableUrl(url, e)
    } catch (e: IllegalStateException) {
        throw unusableUrl(url, e)
    }
}

private fun unusableUrl(
    url: String,
    cause: Exception,
) = NetworkInterceptorAbortedException("network-interceptor: the request URL $url cannot be used: ${cause.message}", cause)

private fun flatten(headers: Headers): List<Header> {
    val list = ArrayList<Header>()
    headers.entries().forEach { (name, values) -> values.forEach { list += header(name, it) } }
    return list
}

private fun header(
    name: String,
    value: String,
): Header =
    Header {
        this.name = name
        this.value = value
    }

private fun toHeaders(headers: List<Header>): Headers = Headers.build { headers.forEach { append(it.name, it.value) } }

/** Contract section 4: a replaced body drops `Content-Encoding` and gets a matching `Content-Length`. */
private fun replacedHeaders(
    headers: List<Header>,
    size: Int,
): List<Header> =
    headers.filterNot {
        it.name.equals(HttpHeaders.ContentEncoding, ignoreCase = true) || it.name.equals(HttpHeaders.ContentLength, ignoreCase = true)
    } + header(HttpHeaders.ContentLength, size.toString())

private fun parseContentType(value: String): ContentType? =
    try {
        ContentType.parse(value)
    } catch (e: Exception) {
        null
    }
