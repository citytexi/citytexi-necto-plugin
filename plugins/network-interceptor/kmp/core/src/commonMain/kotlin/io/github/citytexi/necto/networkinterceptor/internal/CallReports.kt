package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.CapturedBody
import io.github.citytexi.necto.networkinterceptor.InterceptedCall
import io.github.citytexi.necto.networkinterceptor.InterceptedRequest
import io.github.citytexi.necto.networkinterceptor.InterceptedResponse
import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * Hit tracking and call reports (contract section 8). [lock] is the engine's lock: it guards a call's `hit`,
 * `startedReported`, `ended` and `activePause` together with the engine's call map. [report] runs outside it.
 */
internal class CallReports(
    private val output: EngineOutput,
    private val lock: SynchronizedObject,
) {
    fun markHit(call: CallState) {
        synchronized(lock) { call.hit = true }
    }

    fun reportStartedIfHit(call: CallState) {
        val send =
            synchronized(lock) {
                if (call.hit && !call.startedReported && !call.ended) {
                    call.startedReported = true
                    true
                } else {
                    false
                }
            }
        if (send) report(call, InterceptedCall.State.STARTED, null)
    }

    /** Contract section 8 / spec "Network 패널 보고": the final values the app saw. */
    fun report(
        call: CallState,
        state: InterceptedCall.State,
        errorSummary: String?,
    ) {
        val r = output.reporter ?: return
        val isEnd = state != InterceptedCall.State.STARTED
        val response = if (isEnd) call.response else null
        val record =
            InterceptedCall(
                id = call.callId,
                state = state,
                request =
                    InterceptedRequest(
                        method = call.method,
                        url = call.url,
                        startedAtMilliseconds = call.startedAtMilliseconds,
                        headers = call.request.message.headers,
                        body = call.request.currentBody(),
                    ),
                response =
                    response?.let { side ->
                        InterceptedResponse(
                            status = side.message.status,
                            headers = side.message.headers,
                            body = side.currentBody() ?: call.mockBytes?.takeIf { side.needsCapture }?.let { CapturedBody { bytes = it } },
                        )
                    },
                durationMilliseconds = if (isEnd) call.startMark.elapsedNow().inWholeMilliseconds else null,
                errorSummary = errorSummary,
            )
        runCatchingNonFatal { r.report(record) }
            .onFailure { e -> output.logger.log(InterceptorLogger.Level.ERROR, "call reporter failed: ${e.message}") }
    }
}
