package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.AbortReason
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
import io.github.citytexi.necto.networkinterceptor.normalizeUrl
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.Job
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.TimeMark

/** Which message a stage works on. [wire] is the contract's `target` value. */
internal enum class Target(
    val wire: String,
) {
    REQUEST("request"),
    RESPONSE("response"),
}

/** One side (request or response) of a call: the current value plus the body the adapter captured, if any. */
internal class Side(
    val presence: BodyPresence,
    var message: Message,
) {
    var captured: CapturedBody? = null
        private set

    /** The body state made from [captured]; identity tells "still the original body" from "replaced". */
    private var capturedState: BodyState.Bytes? = null

    /** The body exists and is readable, but the adapter has not buffered it yet. */
    val needsCapture: Boolean get() = message.body === BodyState.NotCaptured

    /** Contract section 7: the paused body can be edited only when it is whole and available. */
    val bodyEditable: Boolean
        get() =
            when (val b = message.body) {
                is BodyState.Bytes -> !b.isTruncated
                BodyState.Absent -> true
                else -> false
            }

    fun provide(body: CapturedBody) {
        val state = BodyState.Bytes(body.bytes, body.isTruncated)
        captured = body
        capturedState = state
        if (message.body === BodyState.NotCaptured) message.body = state
    }

    /** The adapter read the body after `needBody` but cannot show it: the body becomes [presence], not bytes. */
    fun markUnavailable(presence: BodyPresence) {
        if (message.body === BodyState.NotCaptured) message.body = initialBody(presence)
    }

    fun bodyChoice(): BodyChoice =
        when (val b = message.body) {
            is BodyState.Bytes -> if (b === capturedState) BodyChoice.Unchanged else BodyChoice.Replaced(b.bytes)
            else -> BodyChoice.Unchanged
        }

    /** The current body as the adapter gave it (original `byteCount`) or as a rule or edit replaced it. */
    fun currentBody(): CapturedBody? =
        when (val b = message.body) {
            is BodyState.Bytes ->
                if (b === capturedState) {
                    captured
                } else {
                    CapturedBody {
                        bytes = b.bytes
                        isTruncated = b.isTruncated
                    }
                }
            else -> null
        }

    /** Adds `body` or `bodyUnavailable` to an event Request/Response (contract section 4). */
    fun putBody(into: MutableMap<String, JsonElement>) {
        val unavailable =
            when (message.body) {
                BodyState.Streaming -> bodyUnavailable(BodyPresence.STREAMING)
                BodyState.NotReadable -> bodyUnavailable(BodyPresence.NOT_READABLE)
                else -> null
            }
        currentBody()?.let { into["body"] = eventBody(it) }
        unavailable?.let { into["bodyUnavailable"] = JsonPrimitive(it) }
    }

    companion object {
        fun initialBody(presence: BodyPresence): BodyState =
            when (presence) {
                BodyPresence.NONE -> BodyState.Absent
                BodyPresence.READABLE -> BodyState.NotCaptured
                BodyPresence.STREAMING -> BodyState.Streaming
                BodyPresence.NOT_READABLE -> BodyState.NotReadable
            }
    }
}

/** Per-call state, keyed by `callId`. Matching always uses [original] (contract section 6 "매칭은 원래 값으로"). */
internal class CallState(
    val callId: String,
    val original: RequestHead,
    val startedAtMilliseconds: Long,
    /** Monotonic start, for the duration: a wall clock change during the call must not move it. */
    val startMark: TimeMark,
) {
    val normalizedUrl: String = normalizeUrl(original.url)
    var method: String = original.method
    var url: String = original.url
    val request = Side(original.body, Message(null, original.headers, Side.initialBody(original.body)))
    var originalResponse: ResponseHead? = null
    var response: Side? = null
    var mockBytes: ByteArray? = null

    /** Matching, supported rules of the current phase, in list order. */
    var rules: List<StoredRule> = emptyList()

    /** Index of the stage to rerun after the adapter provides the body. */
    var resumeAt: Int = 0
    var phase: Phase = Phase.REQUEST
    var failure: String? = null

    // Guarded by the engine lock.
    var hit = false
    var startedReported = false
    var ended = false
    var activePause: Job? = null

    fun side(target: Target): Side =
        when (target) {
            Target.REQUEST -> request
            Target.RESPONSE -> response ?: error("response stage before receiveResponse")
        }

    enum class Phase { REQUEST, REQUEST_BODY, AFTER_REQUEST, RESPONSE, RESPONSE_BODY, DONE }
}

internal sealed interface StageResult {
    object Next : StageResult

    /** Skip the remaining stages of this phase and go on with the current values. */
    object SkipRest : StageResult

    object NeedBody : StageResult

    class Respond(
        val decision: RequestDecision.Respond,
    ) : StageResult

    class Fail(
        val reason: AbortReason,
    ) : StageResult
}

/**
 * One step of contract section 6's apply order. A stage that needs the body returns [StageResult.NeedBody]
 * before it changes anything, and is run again once the body is there. New action types (delay, fault
 * injection) are added as new stages in the lists, without changing the existing stages.
 */
internal interface Stage {
    suspend fun run(call: CallState): StageResult
}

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
        val call = CallState(callId, head, clock.clock.nowEpochMilliseconds(), clock.timeSource.markNow())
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
