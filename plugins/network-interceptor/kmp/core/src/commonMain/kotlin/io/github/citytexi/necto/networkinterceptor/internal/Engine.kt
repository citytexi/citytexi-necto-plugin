package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.AbortReason
import io.github.citytexi.necto.networkinterceptor.BodyChoice
import io.github.citytexi.necto.networkinterceptor.BodyPresence
import io.github.citytexi.necto.networkinterceptor.CallOutcome
import io.github.citytexi.necto.networkinterceptor.CallReporter
import io.github.citytexi.necto.networkinterceptor.CapturedBody
import io.github.citytexi.necto.networkinterceptor.Clock
import io.github.citytexi.necto.networkinterceptor.Header
import io.github.citytexi.necto.networkinterceptor.InterceptedCall
import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import io.github.citytexi.necto.networkinterceptor.InvalidInputException
import io.github.citytexi.necto.networkinterceptor.RequestDecision
import io.github.citytexi.necto.networkinterceptor.RequestHead
import io.github.citytexi.necto.networkinterceptor.RequestStep
import io.github.citytexi.necto.networkinterceptor.ResponseDecision
import io.github.citytexi.necto.networkinterceptor.ResponseHead
import io.github.citytexi.necto.networkinterceptor.ResponseStep
import io.github.citytexi.necto.networkinterceptor.normalizeUrl
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.time.TimeMark
import kotlin.time.TimeSource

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
    private val queue: BreakpointQueue,
    private val tokens: PassThroughTokens,
    private val reporter: CallReporter?,
    private val logger: InterceptorLogger,
    private val clock: Clock,
    private val timeSource: TimeSource,
    private val awaitLoaded: suspend () -> Unit,
) {
    private val lock = SynchronizedObject()
    private val calls = HashMap<String, CallState>()

    private val requestStages: List<Stage> = listOf(ModifyStage(Target.REQUEST), BreakpointStage(Target.REQUEST), MockStage())
    private val responseStages: List<Stage> = listOf(ModifyStage(Target.RESPONSE), BreakpointStage(Target.RESPONSE))

    suspend fun beginCall(
        callId: String,
        head: RequestHead,
    ): RequestStep {
        val call = CallState(callId, head, clock.nowEpochMilliseconds(), timeSource.markNow())
        synchronized(lock) { calls[callId] = call }
        awaitLoaded()
        if (!gate.isConnected) {
            val waiting = matchingRules(call).count { isSupported(it) }
            if (waiting == 0 || !gate.isStartupWindowOpen) return proceedWithoutRules(call)
            if (!gate.awaitConnectionForStartup()) {
                logger.log(
                    InterceptorLogger.Level.INFO,
                    "Necto not connected: waited for $waiting matching rule(s), continuing to the real server without rules",
                )
                return proceedWithoutRules(call)
            }
        }
        val matching = matchingRules(call)
        matching.filterNot { isSupported(it) }.forEach {
            store.recordError(it.id, "unsupportedAction", "action.type ${actionType(it) ?: "?"} is not supported by this app version")
        }
        call.rules = matching.filter { isSupported(it) }
        return runRequestStages(call, 0)
    }

    suspend fun provideRequestBody(
        callId: String,
        body: CapturedBody,
    ): RequestDecision {
        val call = callFor(callId)
        check(call.phase == CallState.Phase.REQUEST_BODY) { "provideRequestBody without a request needBody for $callId" }
        call.request.provide(body)
        return runRequestStages(call, call.resumeAt) as? RequestDecision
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
        if (!gate.isConnected) {
            call.rules = emptyList()
            return finishResponse(call)
        }
        call.rules = matchingRules(call).filter { isSupported(it) }
        return runResponseStages(call, 0)
    }

    suspend fun provideResponseBody(
        callId: String,
        body: CapturedBody,
    ): ResponseDecision {
        val call = callFor(callId)
        check(call.phase == CallState.Phase.RESPONSE_BODY) { "provideResponseBody without a response needBody for $callId" }
        call.side(Target.RESPONSE).provide(body)
        return runResponseStages(call, call.resumeAt) as? ResponseDecision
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
        return runResponseStages(call, call.resumeAt) as? ResponseDecision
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
        if (sendStarted) report(call, InterceptedCall.State.STARTED, null)
        val state = if (outcome == CallOutcome.COMPLETED) InterceptedCall.State.COMPLETED else InterceptedCall.State.FAILED
        val summary =
            when (outcome) {
                CallOutcome.COMPLETED -> null
                CallOutcome.FAILED -> call.failure ?: "failed"
                CallOutcome.CANCELLED -> "cancelled"
            }
        report(call, state, summary)
    }

    fun issuePassThroughToken(callId: String): String = tokens.issue(callId)

    fun isPassThrough(token: String): Boolean = tokens.isValid(token)

    private fun callFor(callId: String): CallState =
        synchronized(lock) { calls[callId] }
            ?: throw IllegalStateException("unknown callId $callId: beginCall missing or endCall already called")

    private suspend fun runRequestStages(
        call: CallState,
        from: Int,
    ): RequestStep {
        call.phase = CallState.Phase.REQUEST
        stages@ for (i in from until requestStages.size) {
            when (val result = requestStages[i].run(call)) {
                StageResult.Next -> Unit
                StageResult.SkipRest -> break@stages
                StageResult.NeedBody -> {
                    call.resumeAt = i
                    call.phase = CallState.Phase.REQUEST_BODY
                    return RequestStep.NeedBody
                }
                is StageResult.Respond -> {
                    finishRequest(call)
                    return result.decision
                }
                is StageResult.Fail -> {
                    call.failure = result.reason.message
                    finishRequest(call)
                    return RequestDecision.Fail(result.reason)
                }
            }
        }
        finishRequest(call)
        return RequestDecision.Proceed(requestHead(call), call.request.bodyChoice())
    }

    private suspend fun runResponseStages(
        call: CallState,
        from: Int,
    ): ResponseStep {
        call.phase = CallState.Phase.RESPONSE
        stages@ for (i in from until responseStages.size) {
            when (val result = responseStages[i].run(call)) {
                StageResult.Next -> Unit
                StageResult.SkipRest -> break@stages
                StageResult.NeedBody -> {
                    call.resumeAt = i
                    call.phase = CallState.Phase.RESPONSE_BODY
                    return ResponseStep.NeedBody
                }
                is StageResult.Fail -> {
                    call.failure = result.reason.message
                    call.phase = CallState.Phase.DONE
                    reportStartedIfHit(call)
                    return ResponseDecision.Fail(result.reason)
                }
                is StageResult.Respond -> error("mock is a request stage")
            }
        }
        return finishResponse(call)
    }

    private fun proceedWithoutRules(call: CallState): RequestDecision {
        call.phase = CallState.Phase.AFTER_REQUEST
        return RequestDecision.Proceed(call.original, BodyChoice.Unchanged)
    }

    private fun finishRequest(call: CallState) {
        call.phase = CallState.Phase.AFTER_REQUEST
        reportStartedIfHit(call)
    }

    private fun finishResponse(call: CallState): ResponseDecision {
        call.phase = CallState.Phase.DONE
        reportStartedIfHit(call)
        val side = call.side(Target.RESPONSE)
        return ResponseDecision.Deliver(responseHead(call, side), side.bodyChoice())
    }

    /** The original head instance when nothing changed, so adapters can tell "untouched" cheaply. */
    private fun requestHead(call: CallState): RequestHead {
        val original = call.original
        val body = call.request.bodyChoice()
        val headers = call.request.message.headers
        if (call.method == original.method && call.url == original.url && headers === original.headers && body === BodyChoice.Unchanged) {
            return original
        }
        val presence = if (body is BodyChoice.Replaced) BodyPresence.READABLE else original.body
        return original
            .toBuilder()
            .apply {
                this.method = call.method
                this.url = call.url
                this.headers = headers
                this.body = presence
            }.build()
    }

    private fun responseHead(
        call: CallState,
        side: Side,
    ): ResponseHead {
        val original = call.originalResponse ?: error("no response head")
        val body = side.bodyChoice()
        val status = side.message.status ?: original.status
        if (status == original.status && side.message.headers === original.headers && body === BodyChoice.Unchanged) return original
        val presence = if (body is BodyChoice.Replaced) BodyPresence.READABLE else original.body
        return original
            .toBuilder()
            .apply {
                this.status = status
                this.headers = side.message.headers
                this.body = presence
            }.build()
    }

    private fun markHit(call: CallState) {
        synchronized(lock) { call.hit = true }
    }

    private fun reportStartedIfHit(call: CallState) {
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
    private fun report(
        call: CallState,
        state: InterceptedCall.State,
        errorSummary: String?,
    ) {
        val r = reporter ?: return
        val isEnd = state != InterceptedCall.State.STARTED
        val response = if (isEnd) call.response else null
        val record =
            InterceptedCall(
                id = call.callId,
                state = state,
                method = call.method,
                url = call.url,
                startedAtMilliseconds = call.startedAtMilliseconds,
                requestHeaders = call.request.message.headers,
                requestBody = call.request.currentBody(),
                status = response?.message?.status,
                responseHeaders = response?.message?.headers ?: emptyList(),
                responseBody =
                    response?.let { side ->
                        side.currentBody() ?: call.mockBytes?.takeIf { side.needsCapture }?.let { CapturedBody { bytes = it } }
                    },
                durationMilliseconds = if (isEnd) call.startMark.elapsedNow().inWholeMilliseconds else null,
                errorSummary = errorSummary,
            )
        try {
            r.report(record)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.log(InterceptorLogger.Level.ERROR, "call reporter failed: ${e.message}")
        }
    }

    private fun matchingRules(call: CallState): List<StoredRule> =
        store.snapshot().filter { stored ->
            val rule = stored.rule
            if ((rule["enabled"] as? JsonPrimitive)?.booleanOrNull != true) return@filter false
            val match = rule["match"] as? JsonObject ?: return@filter false
            // A stored rule from another app version may be malformed: it simply does not match.
            try {
                ruleMatches(match, call.original.method, call.normalizedUrl)
            } catch (e: IllegalArgumentException) {
                false
            }
        }

    private fun action(rule: StoredRule): JsonObject? = rule.rule["action"] as? JsonObject

    private fun actionType(rule: StoredRule): String? = (action(rule)?.get("type") as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun actionTarget(rule: StoredRule): Target? =
        when ((action(rule)?.get("target") as? JsonPrimitive)?.content) {
            "request" -> Target.REQUEST
            "response" -> Target.RESPONSE
            else -> null
        }

    /** Action types this version applies. Anything else is skipped with `lastError` `unsupportedAction`. */
    private fun isSupported(rule: StoredRule): Boolean =
        when (actionType(rule)) {
            "mock" -> true
            "modify", "breakpoint" -> actionTarget(rule) != null
            else -> false
        }

    private fun rulesOf(
        call: CallState,
        type: String,
        target: Target?,
    ): List<StoredRule> = call.rules.filter { actionType(it) == type && (target == null || actionTarget(it) == target) }

    /** Steps 1 and 4: apply every matching modify rule in order, each atomically (contract sections 5, 6). */
    private inner class ModifyStage(
        private val target: Target,
    ) : Stage {
        override suspend fun run(call: CallState): StageResult {
            val rules = rulesOf(call, "modify", target)
            if (rules.isEmpty()) return StageResult.Next
            val side = call.side(target)
            // Ask for the body before applying anything, so a content operation never sees an unread body.
            if (side.needsCapture && rules.any { operations(it)?.let(::needsBodyContent) ?: false }) return StageResult.NeedBody
            for (rule in rules) {
                val ops = operations(rule)
                if (ops == null) {
                    store.recordError(rule.id, "unsupportedOperation", "modify action has no operations array")
                    continue
                }
                val reservation = store.reserve(rule.id) ?: continue
                when (val result = applyOperations(side.message, ops)) {
                    is OperationResult.Applied -> {
                        side.message = result.message
                        store.consume(reservation)
                        markHit(call)
                    }
                    is OperationResult.Failed -> {
                        store.release(reservation)
                        store.recordError(rule.id, result.reason, result.message)
                    }
                }
            }
            return StageResult.Next
        }

        private fun operations(rule: StoredRule): JsonArray? = action(rule)?.get("operations") as? JsonArray
    }

    /** Steps 2 and 5: pause at the first matching breakpoint rule that gets a reservation (contract section 7). */
    private inner class BreakpointStage(
        private val target: Target,
    ) : Stage {
        override suspend fun run(call: CallState): StageResult {
            val rules = rulesOf(call, "breakpoint", target)
            if (rules.isEmpty()) return StageResult.Next
            // No subscriber: the breakpoint passes without reserving (contract section 2, 6).
            if (!gate.awaitSubscriberForStartup()) return StageResult.Next
            val side = call.side(target)
            if (side.needsCapture) return StageResult.NeedBody
            for (rule in rules) {
                val reservation = store.reserve(rule.id) ?: continue
                // Every way a pause ends counts as a hit, so the hit is taken as the pause starts.
                store.consume(reservation)
                markHit(call)
                return pause(call, rule)
            }
            return StageResult.Next
        }

        private suspend fun pause(
            call: CallState,
            rule: StoredRule,
        ): StageResult {
            val requestJson = requestJson(call)
            val responseJson = if (target == Target.RESPONSE) responseJson(call.side(Target.RESPONSE)) else null
            val snapshot =
                PausedSnapshot(
                    target = target.wire,
                    requestBodyEditable = call.request.bodyEditable,
                    responseBodyEditable = call.response?.bodyEditable ?: false,
                )
            val result =
                coroutineScope {
                    val pending =
                        async(start = CoroutineStart.UNDISPATCHED) {
                            queue.pause(rule.id, target.wire, requestJson, responseJson, snapshot)
                        }
                    val endedAlready =
                        synchronized(lock) {
                            call.activePause = pending
                            call.ended
                        }
                    if (endedAlready) pending.cancel()
                    try {
                        pending.await()
                    } catch (e: CancellationException) {
                        // Our own caller cancelled: rethrow. Otherwise endCall(CANCELLED) ended the pause.
                        currentCoroutineContext().ensureActive()
                        null
                    } finally {
                        synchronized(lock) { call.activePause = null }
                    }
                } ?: return StageResult.Fail(AbortReason("network-interceptor: the call was cancelled while paused at a breakpoint"))
            return when (result) {
                is PauseResult.Continue -> {
                    result.requestEdit?.let { applyRequestEdit(call, it) }
                    result.responseEdit?.let { applyResponseEdit(call.side(Target.RESPONSE), it) }
                    StageResult.Next
                }
                PauseResult.Abort -> StageResult.Fail(AbortReason("network-interceptor aborted the call at breakpoint rule ${rule.id}"))
                // Contract section 2: no rule applies once Necto is gone, so the later stages (mock) are skipped.
                // What applied while connected stays. A `timeout` ending happened while connected: go on.
                is PauseResult.Original ->
                    if (result.reason == BreakpointQueue.DISCONNECTED) StageResult.SkipRest else StageResult.Next
            }
        }
    }

    /** Step 3: the first matching mock rule that gets a reservation answers without the server. */
    private inner class MockStage : Stage {
        override suspend fun run(call: CallState): StageResult {
            for (rule in rulesOf(call, "mock", null)) {
                val decision =
                    try {
                        mockResponse(rule)
                    } catch (e: InvalidInputException) {
                        store.recordError(rule.id, "unsupportedAction", "mock response cannot be used: ${e.message}")
                        continue
                    }
                val reservation = store.reserve(rule.id) ?: continue
                store.consume(reservation)
                markHit(call)
                call.mockBytes = decision.bytes
                return StageResult.Respond(decision)
            }
            return StageResult.Next
        }

        private fun mockResponse(rule: StoredRule): RequestDecision.Respond {
            val response = action(rule)?.get("response") as? JsonObject ?: throw InvalidInputException("no response object")
            val status =
                (response["status"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
                    ?: throw InvalidInputException("status is not an integer")
            val headers = response["headers"]?.let { parseHeaders(it) } ?: emptyList()
            val bytes =
                response["body"]?.let {
                    Validator.decodeBody(
                        it as? JsonObject ?: throw InvalidInputException("body is not an object"),
                    )
                }
            return RequestDecision.Respond(status, headers, bytes)
        }
    }

    private fun requestJson(call: CallState): JsonObject {
        val map = LinkedHashMap<String, JsonElement>()
        map["method"] = JsonPrimitive(call.method)
        map["url"] = JsonPrimitive(call.url)
        map["headers"] = headersJson(call.request.message.headers)
        call.request.putBody(map)
        return JsonObject(map)
    }

    private fun responseJson(side: Side): JsonObject {
        val map = LinkedHashMap<String, JsonElement>()
        map["status"] = JsonPrimitive(side.message.status)
        map["headers"] = headersJson(side.message.headers)
        side.putBody(map)
        return JsonObject(map)
    }

    /** Applies a validated `RequestEdit` (contract section 7): omitted fields keep the paused value. */
    private fun applyRequestEdit(
        call: CallState,
        edit: JsonObject,
    ) {
        (edit["method"] as? JsonPrimitive)?.let { call.method = it.content }
        (edit["url"] as? JsonPrimitive)?.let { call.url = it.content }
        edit["headers"]?.let { call.request.message.headers = parseHeaders(it) }
        (edit["body"] as? JsonObject)?.let { call.request.message.body = BodyState.Bytes(Validator.decodeBody(it), isTruncated = false) }
    }

    private fun applyResponseEdit(
        side: Side,
        edit: JsonObject,
    ) {
        (edit["status"] as? JsonPrimitive)?.intOrNull?.let { side.message.status = it }
        edit["headers"]?.let { side.message.headers = parseHeaders(it) }
        (edit["body"] as? JsonObject)?.let { side.message.body = BodyState.Bytes(Validator.decodeBody(it), isTruncated = false) }
    }

    private fun headersJson(headers: List<Header>): JsonArray =
        JsonArray(
            headers.map { JsonObject(mapOf("name" to JsonPrimitive(it.name), "value" to JsonPrimitive(it.value))) },
        )

    private fun parseHeaders(element: JsonElement): List<Header> {
        val array = element as? JsonArray ?: throw InvalidInputException("headers is not an array")
        return array.map { h ->
            val o = h as? JsonObject ?: throw InvalidInputException("header is not an object")
            val name =
                (o["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw InvalidInputException("header name is not a string")
            val value =
                (o["value"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                    ?: throw InvalidInputException("header value is not a string")
            Header {
                this.name = name
                this.value = value
            }
        }
    }
}
