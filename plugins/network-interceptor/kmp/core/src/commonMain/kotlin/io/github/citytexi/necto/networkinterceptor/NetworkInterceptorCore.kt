package io.github.citytexi.necto.networkinterceptor

import io.github.citytexi.necto.networkinterceptor.internal.BreakpointQueue
import io.github.citytexi.necto.networkinterceptor.internal.Engine
import io.github.citytexi.necto.networkinterceptor.internal.Gate
import io.github.citytexi.necto.networkinterceptor.internal.PassThroughTokens
import io.github.citytexi.necto.networkinterceptor.internal.RuleStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

/** Entry points the platform registration calls with the JSON the Necto panel sends. */
/**
 * Sealed so new contract operations can be added without breaking implementers outside this module.
 */
public sealed interface InterceptorHandlers {
    public suspend fun rulesList(input: JsonElement): JsonElement
    public suspend fun rulesSet(input: JsonElement): JsonElement
    public suspend fun rulesRemove(input: JsonElement): JsonElement

    /** Throws [InvalidInputException] at once when [input] is not a JSON object. */
    public fun interceptsObserve(input: JsonElement): Flow<JsonElement>
    public suspend fun interceptsResume(input: JsonElement): JsonElement
}

/**
 * The interceptor core: one per app. Holds the rules, applies them to calls through the adapter functions
 * (contract section 8), and serves the bridge [handlers].
 */
public class NetworkInterceptorCore(
    storage: RuleStorage,
    connection: ConnectionState,
    config: NetworkInterceptorConfig = NetworkInterceptorConfig(),
    reporter: CallReporter? = null,
    logger: InterceptorLogger = InterceptorLogger.None,
    clock: Clock = Clock.System,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val store = RuleStore(storage, clock, logger, scope)
    private val loaded = CompletableDeferred<Unit>()

    // Created here so the startup wait window opens when the core is created (contract section 2).
    private val gate = Gate(connection, config.startupWaitMilliseconds, scope)
    private val breakpoints = BreakpointQueue(clock, config.breakpointTimeoutMilliseconds, gate)
    private val engine = Engine(store, gate, breakpoints, PassThroughTokens(), reporter, logger, clock) { loaded.await() }

    public val handlers: InterceptorHandlers = CoreHandlers(store, breakpoints) { loaded.await() }

    init {
        scope.launch {
            try {
                store.load()
            } finally {
                loaded.complete(Unit)
            }
        }
    }

    /** Request stage (contract section 6 steps 1-3). May suspend for the startup wait and a request breakpoint. */
    public suspend fun beginCall(callId: String, head: RequestHead): RequestStep = engine.beginCall(callId, head)

    /** Continues the request stage after [RequestStep.NeedBody]. May suspend for a request breakpoint. */
    public suspend fun provideRequestBody(callId: String, body: CapturedBody): RequestDecision =
        engine.provideRequestBody(callId, body)

    /** Response stage (steps 4-5) for the final response, or the mock response after [RequestDecision.Respond]. */
    public suspend fun receiveResponse(callId: String, head: ResponseHead): ResponseStep = engine.receiveResponse(callId, head)

    /** Continues the response stage after [ResponseStep.NeedBody]. May suspend for a response breakpoint. */
    public suspend fun provideResponseBody(callId: String, body: CapturedBody): ResponseDecision =
        engine.provideResponseBody(callId, body)

    /** Call exactly once per call on every ending path. [CallOutcome.CANCELLED] ends the call's breakpoint as `cancelled`. */
    public fun endCall(callId: String, outcome: CallOutcome): Unit = engine.endCall(callId, outcome)

    /** Outer adapter: a one-use marker token for [PASS_THROUGH_HEADER], valid until [endCall] of [callId]. */
    public fun issuePassThroughToken(callId: String): String = engine.issuePassThroughToken(callId)

    /** Inner adapter: whether [token] marks a call an outer adapter already handles. */
    public fun isPassThrough(token: String): Boolean = engine.isPassThrough(token)
}
