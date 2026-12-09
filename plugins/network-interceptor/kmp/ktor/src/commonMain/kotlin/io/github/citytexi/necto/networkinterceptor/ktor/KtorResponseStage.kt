package io.github.citytexi.necto.networkinterceptor.ktor

import io.github.citytexi.necto.networkinterceptor.BODY_CAPTURE_LIMIT
import io.github.citytexi.necto.networkinterceptor.BodyChoice
import io.github.citytexi.necto.networkinterceptor.BodyPresence
import io.github.citytexi.necto.networkinterceptor.CapturedBody
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorCore
import io.github.citytexi.necto.networkinterceptor.ResponseDecision
import io.github.citytexi.necto.networkinterceptor.ResponseHead
import io.github.citytexi.necto.networkinterceptor.ResponseStep
import io.ktor.client.call.HttpClientCall
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.cancel

/** HTTP 101 Switching Protocols: the connection becomes a stream. */
private const val SWITCHING_PROTOCOLS = 101

/** Response stage of one call, for a response from the server (contract section 8 `receiveResponse`, `deliver`). */
internal class KtorResponseStage(
    private val core: NetworkInterceptorCore,
    private val callId: String,
) {
    suspend fun receive(call: HttpClientCall): HttpClientCall {
        val response = call.response
        val encoding =
            response.headers[HttpHeaders.ContentEncoding]
                ?.trim()
                ?.takeIf { it.isNotEmpty() && !it.equals("identity", ignoreCase = true) }
        val head =
            ResponseHead {
                status = response.status.value
                headers = KtorHeaders.flatten(response.headers)
                body = responsePresence(call, encoding)
            }
        var capture: KtorBodies.Capture? = null
        var step: ResponseStep = core.receiveResponse(callId, head)
        if (step is ResponseStep.NeedBody) {
            val captured = KtorBodies.capture(KtorCalls.rawContent(response), BODY_CAPTURE_LIMIT + 1)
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
                    val body = if (capture != null) KtorBodies.concat(capture, call) else KtorCalls.rawContent(call.response)
                    result.head.headers to body
                }
                is BodyChoice.Replaced -> {
                    capture?.discard()
                    KtorHeaders.replacedHeaders(result.head.headers, choice.bytes.size) to ByteReadChannel(choice.bytes)
                }
                BodyChoice.None -> {
                    capture?.discard()
                    result.head.headers to ByteReadChannel.Empty
                }
            }
        return KtorCalls.replaceResponse(call, result.head.status, KtorHeaders.toHeaders(headers), body)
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
    ): CapturedBody? =
        when {
            capture.prefix.isEmpty() && capture.rest == null -> CapturedBody { bytes = ByteArray(0) }
            capture.rest == null -> decodeContent(encoding, capture.prefix)?.let { KtorBodies.toCore(it, true, null) }
            else ->
                CapturedBody {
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
        val contentType = response.headers[HttpHeaders.ContentType]?.let(KtorHeaders::parseContentType)
        return when {
            response.status.value == SWITCHING_PROTOCOLS -> BodyPresence.STREAMING
            contentType?.match(KtorHeaders.EVENT_STREAM) == true -> BodyPresence.STREAMING
            encoding != null && !supportsContentEncoding(encoding) -> BodyPresence.NOT_READABLE
            else -> BodyPresence.READABLE
        }
    }
}
