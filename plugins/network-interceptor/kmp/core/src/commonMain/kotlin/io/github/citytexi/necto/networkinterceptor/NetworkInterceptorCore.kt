package io.github.citytexi.necto.networkinterceptor

import io.github.citytexi.necto.networkinterceptor.internal.BreakpointQueue
import io.github.citytexi.necto.networkinterceptor.internal.Gate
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

@Suppress("unused")
public class NetworkInterceptorCore(
    storage: RuleStorage,
    private val connection: ConnectionState,
    private val config: NetworkInterceptorConfig = NetworkInterceptorConfig(),
    private val reporter: CallReporter? = null,
    private val logger: InterceptorLogger = InterceptorLogger.None,
    private val clock: Clock = Clock.System,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val store = RuleStore(storage, clock, logger, scope)
    private val loaded = CompletableDeferred<Unit>()

    // Created here so the startup wait window opens when the core is created (contract section 2).
    private val gate = Gate(connection, config.startupWaitMilliseconds, scope)
    private val breakpoints = BreakpointQueue(clock, config.breakpointTimeoutMilliseconds, gate)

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
}
