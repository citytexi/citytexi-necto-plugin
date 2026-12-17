package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.BodyChoice
import io.github.citytexi.necto.networkinterceptor.CallOutcome
import io.github.citytexi.necto.networkinterceptor.RequestDecision
import io.github.citytexi.necto.networkinterceptor.RequestHead
import io.github.citytexi.necto.networkinterceptor.RequestStep
import io.github.citytexi.necto.networkinterceptor.normalizeUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/** One call through the interceptor: drives the core's adapter functions in order (contract section 8). */
internal class OkHttpCall(
    private val calls: CoreCalls,
    private val chain: Interceptor.Chain,
    private val callId: String,
) {
    private val call = chain.call()
    private val responseStage = ResponseStage(calls, callId)

    /** How the call ended, for [run]'s `finally`. */
    private var outcome = CallOutcome.FAILED
    private var interrupted = false

    /** Runs the call; calls `endCall` exactly once whatever happens. */
    fun run(request: Request): Response {
        try {
            val response = intercept(request)
            outcome = CallOutcome.COMPLETED
            return response
        } catch (e: WaitInterruptedException) {
            interrupted = true
            throw e
        } finally {
            if (outcome != CallOutcome.COMPLETED && (interrupted || call.isCanceled())) outcome = CallOutcome.CANCELLED
            calls.endCall(callId, outcome)
        }
    }

    private fun intercept(request: Request): Response {
        val head =
            RequestHead {
                method = request.method
                url = normalizeUrl(request.url.toString())
                headers = OkHttpHeaders.requestHeaders(request)
                body = RequestBodies.presence(request.body)
            }
        var step: RequestStep = CoreBridge.await(call) { calls.beginCall(callId, head) }
        if (step is RequestStep.NeedBody) {
            // NeedBody comes only for a readable body (contract section 8), which is never null.
            val body = RequestBodies.capture(checkNotNull(request.body) { "network-interceptor: NeedBody for a request without a body" })
            step = CoreBridge.await(call) { calls.provideRequestBody(callId, body) }
        }
        return when (val decision = step as RequestDecision) {
            is RequestDecision.Fail -> throw Aborts.of(decision.reason)
            is RequestDecision.Respond -> responseStage.receiveMock(call, request, decision)
            is RequestDecision.Proceed -> {
                val edited = decision.head !== head || decision.body !== BodyChoice.Unchanged
                val outgoing = if (edited) RequestEdits.apply(request, decision.head, decision.body, calls.logger) else request
                responseStage.receive(call, proceed(outgoing, edited))
            }
        }
    }

    /** Sends [request]; a request a rule or an edit changed that OkHttp refuses fails like a network failure. */
    private fun proceed(
        request: Request,
        edited: Boolean,
    ): Response =
        try {
            chain.proceed(request)
        } catch (e: IllegalArgumentException) {
            if (!edited) throw e
            throw Aborts.refused(e)
        }
}
