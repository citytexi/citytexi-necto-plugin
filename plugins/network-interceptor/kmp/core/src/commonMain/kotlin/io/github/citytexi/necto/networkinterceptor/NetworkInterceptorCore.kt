package io.github.citytexi.necto.networkinterceptor

import io.github.citytexi.necto.networkinterceptor.internal.BreakpointQueue
import io.github.citytexi.necto.networkinterceptor.internal.CallClock
import io.github.citytexi.necto.networkinterceptor.internal.Engine
import io.github.citytexi.necto.networkinterceptor.internal.EngineOutput
import io.github.citytexi.necto.networkinterceptor.internal.Gate
import io.github.citytexi.necto.networkinterceptor.internal.RuleStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

/**
 * Entry points the platform registration calls with the JSON the Necto panel sends. Sealed so new contract
 * operations can be added without breaking implementers outside this module.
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
 *
 * Optional collaborators (reporter, logger, clock, coroutine scope) and settings come in [config]; new options
 * are added there, so these constructors keep their signatures. See [NetworkInterceptorConfig.scope] for what
 * happens when the scope is cancelled.
 *
 * Create one core for the app's lifetime. A core that is dropped early should be [close]d: without an injected
 * scope it runs connection tracking and timers in a scope it made itself, and only [close] ends them.
 */
public class NetworkInterceptorCore(
    storage: RuleStorage,
    connection: ConnectionState,
    config: NetworkInterceptorConfig,
) : AutoCloseable {
    /** A core with every option at its default ([NetworkInterceptorConfig.Default]). */
    public constructor(storage: RuleStorage, connection: ConnectionState) : this(storage, connection, NetworkInterceptorConfig.Default)

    /**
     * The app's logger ([NetworkInterceptorConfig.logger]), or one that drops everything. Adapters log through it
     * too, so the app sees the core's and the adapters' messages in one place.
     */
    public val logger: InterceptorLogger = config.logger ?: InterceptorLogger.None
    private val clock = config.clock

    /** The scope this core made because none was injected; null when [NetworkInterceptorConfig.scope] was given. */
    private val ownScope: CoroutineScope? = if (config.scope == null) CoroutineScope(SupervisorJob() + Dispatchers.Default) else null
    private val scope: CoroutineScope = config.scope ?: ownScope!!
    private val store = RuleStore(storage, clock, logger, scope)
    private val loaded = CompletableDeferred<Unit>()

    // Created here so the startup wait window opens when the core is created (contract section 2).
    private val gate = Gate(connection, config.startupWaitMilliseconds, scope)
    private val breakpoints = BreakpointQueue(clock, config.timeSource, config.breakpointTimeoutMilliseconds, gate)
    private val engine =
        Engine(store, gate, breakpoints, EngineOutput(config.reporter, logger), CallClock(clock, config.timeSource)) { loaded.await() }

    public val handlers: InterceptorHandlers = CoreHandlers(store, breakpoints) { loaded.await() }

    init {
        scope.launch {
            try {
                store.load()
            } finally {
                store.abandonLoadIfUnfinished()
                loaded.complete(Unit)
            }
        }
        // A cancelled scope runs neither the load above nor the startup window timer: without this, calls and
        // handlers would wait for them forever. Runs at once when the scope is already cancelled.
        scope.coroutineContext[Job]?.invokeOnCompletion {
            store.abandonLoadIfUnfinished()
            loaded.complete(Unit)
            gate.closeStartupWindow()
        }
    }

    /** Request stage (contract section 6 steps 1-3). May suspend for the startup wait and a request breakpoint. */
    public suspend fun beginCall(
        callId: String,
        head: RequestHead,
    ): RequestStep = engine.beginCall(callId, head)

    /** Continues the request stage after [RequestStep.NeedBody]. May suspend for a request breakpoint. */
    public suspend fun provideRequestBody(
        callId: String,
        body: CapturedBody,
    ): RequestDecision = engine.provideRequestBody(callId, body)

    /** Response stage (steps 4-5) for the final response, or the mock response after [RequestDecision.Respond]. */
    public suspend fun receiveResponse(
        callId: String,
        head: ResponseHead,
    ): ResponseStep = engine.receiveResponse(callId, head)

    /** Continues the response stage after [ResponseStep.NeedBody]. May suspend for a response breakpoint. */
    public suspend fun provideResponseBody(
        callId: String,
        body: CapturedBody,
    ): ResponseDecision = engine.provideResponseBody(callId, body)

    /**
     * Continues the response stage after [ResponseStep.NeedBody] when the adapter read the body but cannot show it,
     * for example a `Content-Encoding` whose bytes do not decode. [presence] must be [BodyPresence.NOT_READABLE]
     * (contract section 8); any other value is misuse and throws [IllegalStateException], like the other adapter
     * functions called out of order, and the call keeps waiting for its body. The body is then handled as when
     * [receiveResponse] got that presence (contract section 7 "바디를 읽을 수 없는 경우"): operations that need its
     * content fail, a breakpoint pauses without it, and the decision's body is [BodyChoice.Unchanged] unless a rule
     * or an edit replaced it, so the adapter passes the original bytes on. May suspend for a response breakpoint.
     */
    public suspend fun provideResponseBodyUnavailable(
        callId: String,
        presence: BodyPresence,
    ): ResponseDecision = engine.provideResponseBodyUnavailable(callId, presence)

    /** Call exactly once per call on every ending path. [CallOutcome.CANCELLED] ends the call's breakpoint as `cancelled`. */
    public fun endCall(
        callId: String,
        outcome: CallOutcome,
    ): Unit = engine.endCall(callId, outcome)

    /** Outer adapter: a one-use marker token for [PASS_THROUGH_HEADER], valid until [endCall] of [callId]. */
    public fun issuePassThroughToken(callId: String): String = engine.issuePassThroughToken(callId)

    /** Inner adapter: whether [token] marks a call an outer adapter already handles. */
    public fun isPassThrough(token: String): Boolean = engine.isPassThrough(token)

    /**
     * Cancels the scope this core made for itself (when [NetworkInterceptorConfig.scope] is null), ending its
     * connection tracking, startup timer and pending debounced saves (hit counts of the last moment may not be
     * stored). An injected scope belongs to the caller and is left running. Safe to call more than once.
     *
     * After closing, the core behaves as with a cancelled scope (see [NetworkInterceptorConfig.scope]): calls go on
     * without waiting, and stored rules that were not loaded yet stay on disk untouched.
     */
    override fun close() {
        ownScope?.cancel()
    }
}
