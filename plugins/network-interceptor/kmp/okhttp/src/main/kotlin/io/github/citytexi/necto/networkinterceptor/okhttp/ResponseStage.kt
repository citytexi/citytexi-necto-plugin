package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.BODY_CAPTURE_LIMIT
import io.github.citytexi.necto.networkinterceptor.BodyChoice
import io.github.citytexi.necto.networkinterceptor.BodyPresence
import io.github.citytexi.necto.networkinterceptor.CapturedBody
import io.github.citytexi.necto.networkinterceptor.RequestDecision
import io.github.citytexi.necto.networkinterceptor.ResponseDecision
import io.github.citytexi.necto.networkinterceptor.ResponseHead
import io.github.citytexi.necto.networkinterceptor.ResponseStep
import okhttp3.Call
import okhttp3.MediaType
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody

/** Response stage of one call (contract section 8 `receiveResponse`, `deliver`). */
internal class ResponseStage(
    private val calls: CoreCalls,
    private val callId: String,
) {
    /** Applies the response rules to [response], the final response from the server. */
    fun receive(
        call: Call,
        response: Response,
    ): Response {
        val encoding = ResponseBodies.encoding(response.headers)
        val head =
            ResponseHead {
                status = response.code
                headers = OkHttpHeaders.toCore(response.headers)
                body =
                    ResponseBodies.presence(
                        code = response.code,
                        headers = response.headers,
                        duplexRequest = response.request.body?.isDuplex() == true,
                    )
            }
        var decided = false
        val step =
            try {
                decide(call, head, response, encoding).also { decided = true }
            } finally {
                // The app never gets this response: release its connection.
                if (!decided) response.close()
            }
        return when (step) {
            is ResponseDecision.Fail -> {
                response.close()
                throw Aborts.of(step.reason)
            }
            is ResponseDecision.Deliver ->
                try {
                    deliver(response, head, step)
                } catch (e: IllegalArgumentException) {
                    // An edited head OkHttp does not accept: the app never gets this response.
                    response.close()
                    throw Aborts.refusedResponse(e)
                }
        }
    }

    /** Applies the response rules to the mock response of [decision] for [request]. */
    fun receiveMock(
        call: Call,
        request: Request,
        decision: RequestDecision.Respond,
    ): Response {
        val mockBytes = decision.bytes
        val head =
            ResponseHead {
                status = decision.status
                headers = decision.headers
                body = if (mockBytes == null) BodyPresence.NONE else BodyPresence.READABLE
            }
        var step: ResponseStep = CoreBridge.await(call) { calls.receiveResponse(callId, head) }
        if (step is ResponseStep.NeedBody) {
            val body = ResponseBodies.toCore(mockBytes ?: ByteArray(0), true, null)
            step = CoreBridge.await(call) { calls.provideResponseBody(callId, body) }
        }
        return when (val result = step as ResponseDecision) {
            is ResponseDecision.Fail -> throw Aborts.of(result.reason)
            is ResponseDecision.Deliver -> {
                val (headers, bytes) =
                    when (val choice = result.body) {
                        // Contract section 5: the adapter sets Content-Length to match the mock body.
                        BodyChoice.Unchanged ->
                            if (mockBytes == null) {
                                result.head.headers to ByteArray(0)
                            } else {
                                OkHttpHeaders.replacedHeaders(result.head.headers, mockBytes.size) to mockBytes
                            }
                        is BodyChoice.Replaced -> OkHttpHeaders.replacedHeaders(result.head.headers, choice.bytes.size) to choice.bytes
                        BodyChoice.None -> OkHttpHeaders.replacedHeaders(result.head.headers, 0) to ByteArray(0)
                    }
                try {
                    MockResponses.build(request, result.head.status, headers, bytes)
                } catch (e: IllegalArgumentException) {
                    throw Aborts.refusedResponse(e)
                }
            }
        }
    }

    private fun decide(
        call: Call,
        head: ResponseHead,
        response: Response,
        encoding: String?,
    ): ResponseDecision {
        val step = CoreBridge.await(call) { calls.receiveResponse(callId, head) }
        if (step !is ResponseStep.NeedBody) return step as ResponseDecision
        // Reads ahead without consuming: the response keeps its whole body for `unchanged`.
        val peeked = response.peekBody(BODY_CAPTURE_LIMIT + 1L).bytes()
        val isWhole = peeked.size <= BODY_CAPTURE_LIMIT
        val body =
            if (encoding == null) {
                ResponseBodies.toCore(peeked, isWhole, response.headers[OkHttpHeaders.CONTENT_LENGTH]?.toLongOrNull())
            } else {
                decodedForCore(encoding, peeked, isWhole)
            }
        // A body that does not decode is not readable (contract section 7), not too large; its bytes go on as is.
        return if (body != null) {
            CoreBridge.await(call) { calls.provideResponseBody(callId, body) }
        } else {
            CoreBridge.await(call) { calls.provideResponseBodyUnavailable(callId, BodyPresence.NOT_READABLE) }
        }
    }

    /**
     * The decoded body for the core, or `null` when the whole body was read but does not decode. A compressed body
     * larger than the capture limit cannot be decoded from its first bytes, so the core gets an empty, truncated
     * preview: body edits then fail as `bodyTooLarge`.
     */
    private fun decodedForCore(
        encoding: String,
        peeked: ByteArray,
        isWhole: Boolean,
    ): CapturedBody? =
        when {
            peeked.isEmpty() -> CapturedBody { bytes = ByteArray(0) }
            isWhole -> ResponseBodies.decodeContent(encoding, peeked)?.let { ResponseBodies.toCore(it, true, null) }
            else ->
                CapturedBody {
                    bytes = ByteArray(0)
                    byteCount = peeked.size.toLong()
                    isTruncated = true
                }
        }

    private fun deliver(
        response: Response,
        original: ResponseHead,
        result: ResponseDecision.Deliver,
    ): Response {
        val choice = result.body
        if (result.head === original && choice === BodyChoice.Unchanged) return response
        val builder = response.newBuilder().code(result.head.status)
        return when (choice) {
            BodyChoice.Unchanged ->
                builder
                    .headers(OkHttpHeaders.toOkHttp(result.head.headers))
                    .body(retyped(response.body, OkHttpHeaders.mediaType(result.head.headers)))
                    .build()
            is BodyChoice.Replaced -> {
                response.close()
                val headers = OkHttpHeaders.replacedHeaders(result.head.headers, choice.bytes.size)
                builder
                    .headers(OkHttpHeaders.toOkHttp(headers))
                    .body(choice.bytes.toResponseBody(OkHttpHeaders.mediaType(headers)))
                    .build()
            }
            BodyChoice.None -> {
                response.close()
                val headers = OkHttpHeaders.replacedHeaders(result.head.headers, 0)
                builder
                    .headers(OkHttpHeaders.toOkHttp(headers))
                    .body(ByteArray(0).toResponseBody(OkHttpHeaders.mediaType(headers)))
                    .build()
            }
        }
    }

    /**
     * [body] with [mediaType] as its content type. Apps read the charset from `body.contentType()`, so an edited
     * `Content-Type` must reach the body too. The stream is kept, so a large body stays whole.
     */
    private fun retyped(
        body: ResponseBody?,
        mediaType: MediaType?,
    ): ResponseBody? =
        if (body == null || body.contentType() == mediaType) {
            body
        } else {
            body.source().asResponseBody(mediaType, body.contentLength())
        }
}
