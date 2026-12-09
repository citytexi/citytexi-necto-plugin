package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.BodyChoice
import io.github.citytexi.necto.networkinterceptor.BodyPresence
import io.github.citytexi.necto.networkinterceptor.CallOutcome
import io.github.citytexi.necto.networkinterceptor.CapturedBody
import io.github.citytexi.necto.networkinterceptor.InterceptedCall
import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import io.github.citytexi.necto.networkinterceptor.RequestDecision
import io.github.citytexi.necto.networkinterceptor.RequestHead
import io.github.citytexi.necto.networkinterceptor.RequestStep
import io.github.citytexi.necto.networkinterceptor.ResponseDecision
import io.github.citytexi.necto.networkinterceptor.ResponseHead
import io.github.citytexi.necto.networkinterceptor.ResponseStep
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.Job

/**
 * The interception engine behind the adapter API (contract sections 2, 6, 7, 8).
 * Request phase: modify, breakpoint, mock. Response phase: modify, breakpoint.
 */
internal class Engine(
    private val store: RuleStore,
    private val gate: Gate,
    queue: BreakpointQueue,
    private val output: EngineOutput,
    private val clock: CallClock,
    private val awaitLoaded: suspend () -> Unit,
) {
    private val lock = SynchronizedObject()
    private val calls = HashMap<String, CallState>()
    private val tokens = PassThroughTokens()
    private val reports = CallReports(output, lock)

    private val runner =
        StageRunner(
            requestStages =
                listOf(
                    ModifyStage(Target.REQUEST, store, reports),
                    BreakpointStage(Target.REQUEST, gate, store, queue, reports, lock),
                    MockStage(store, reports),
                ),
            responseStages =
                listOf(
                    ModifyStage(Target.RESPONSE, store, reports),
                    BreakpointStage(Target.RESPONSE, gate, store, queue, reports, lock),
                ),
            reports = reports,
        )

    suspend fun beginCall(
        callId: String,
        head: RequestHead,
    ): RequestStep {
        val call = CallState(callId, head, clock.wallClock.nowEpochMilliseconds(), clock.timeSource.markNow())
        synchronized(lock) { calls[callId] = call }
        awaitLoaded()
        if (!gate.isConnected && !awaitConnection(call)) return runner.proceedWithoutRules(call)
        val matching = RuleActions.matching(store.snapshot(), call)
        matching.filterNot { RuleActions.isSupported(it) }.forEach {
            store.recordError(it.id, "unsupportedAction", "action.type ${RuleActions.type(it) ?: "?"} is not supported by this app version")
        }
        call.rules = matching.filter { RuleActions.isSupported(it) }
        return runner.runRequest(call, 0)
    }

    suspend fun provideRequestBody(
        callId: String,
        body: CapturedBody,
    ): RequestDecision {
        val call = callFor(callId)
        check(call.phase == CallState.Phase.REQUEST_BODY) { "provideRequestBody without a request needBody for $callId" }
        call.request.provide(body)
        return runner.runRequest(call, call.resumeAt) as? RequestDecision
            ?: error("request stage asked for the body twice")
    }

    suspend fun receiveResponse(
        callId: String,
        head: ResponseHead,
    ): ResponseStep {
        val call = synchronized(lock) { calls[callId] } ?: return ResponseDecision.Deliver(head, BodyChoice.Unchanged)
        call.originalResponse = head
        call.response = Side(head.body, Message(head.status, head.headers, Side.initialBody(head.body)))
        call.phase = CallState.Phase.RESPONSE
        // Contract section 2: the response stage checks the connection on its own and never waits.
        val connected = gate.isConnected
        call.rules = if (connected) RuleActions.matching(store.snapshot(), call).filter { RuleActions.isSupported(it) } else emptyList()
        return if (connected) runner.runResponse(call, 0) else runner.finishResponse(call)
    }

    suspend fun provideResponseBody(
        callId: String,
        body: CapturedBody,
    ): ResponseDecision {
        val call = callFor(callId)
        check(call.phase == CallState.Phase.RESPONSE_BODY) { "provideResponseBody without a response needBody for $callId" }
        call.side(Target.RESPONSE).provide(body)
        return runner.runResponse(call, call.resumeAt) as? ResponseDecision
            ?: error("response stage asked for the body twice")
    }

    suspend fun provideResponseBodyUnavailable(
        callId: String,
        presence: BodyPresence,
    ): ResponseDecision {
        // Contract section 8: `presence: notReadable`. A body the adapter read whole is not a streaming body.
        check(presence == BodyPresence.NOT_READABLE) { "provideResponseBodyUnavailable takes NOT_READABLE, not $presence" }
        val call = callFor(callId)
        check(call.phase == CallState.Phase.RESPONSE_BODY) { "provideResponseBodyUnavailable without a response needBody for $callId" }
        call.side(Target.RESPONSE).markUnavailable(presence)
        return runner.runResponse(call, call.resumeAt) as? ResponseDecision
            ?: error("response stage asked for the body twice")
    }

    fun endCall(
        callId: String,
        outcome: CallOutcome,
    ) {
        tokens.release(callId)
        var sendStarted = false
        var pause: Job? = null
        val call =
            synchronized(lock) {
                val c = calls.remove(callId) ?: return@synchronized null
                c.ended = true
                pause = c.activePause
                if (c.hit && !c.startedReported) {
                    c.startedReported = true
                    sendStarted = true
                }
                c
            } ?: return
        // Contract section 8: a cancelled call ends its breakpoint as `cancelled`.
        if (outcome == CallOutcome.CANCELLED) pause?.cancel()
        if (!call.hit) return
        if (sendStarted) reports.report(call, InterceptedCall.State.STARTED, null)
        val state = if (outcome == CallOutcome.COMPLETED) InterceptedCall.State.COMPLETED else InterceptedCall.State.FAILED
        val summary =
            when (outcome) {
                CallOutcome.COMPLETED -> null
                CallOutcome.FAILED -> call.failure ?: "failed"
                CallOutcome.CANCELLED -> "cancelled"
            }
        reports.report(call, state, summary)
    }

    fun issuePassThroughToken(callId: String): String = tokens.issue(callId)

    fun isPassThrough(token: String): Boolean = tokens.isValid(token)

    private fun callFor(callId: String): CallState =
        synchronized(lock) { calls[callId] }
            ?: error("unknown callId $callId: beginCall missing or endCall already called")

    /**
     * Contract section 2: while disconnected, a call with a supported matching rule waits in the startup window.
     * True when Necto connected in time; false when the call goes on to the real server without rules.
     */
    private suspend fun awaitConnection(call: CallState): Boolean {
        val waiting = RuleActions.matching(store.snapshot(), call).count { RuleActions.isSupported(it) }
        if (waiting == 0 || !gate.isStartupWindowOpen) return false
        val connected = gate.awaitConnectionForStartup()
        if (!connected) {
            output.logger.log(
                InterceptorLogger.Level.INFO,
                "Necto not connected: waited for $waiting matching rule(s), continuing to the real server without rules",
            )
        }
        return connected
    }
}
