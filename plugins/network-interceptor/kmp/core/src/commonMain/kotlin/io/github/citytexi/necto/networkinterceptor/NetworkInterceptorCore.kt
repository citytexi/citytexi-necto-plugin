package io.github.citytexi.necto.networkinterceptor

import io.github.citytexi.necto.networkinterceptor.internal.RuleHandlers
import io.github.citytexi.necto.networkinterceptor.internal.RuleStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

/** Entry points the platform registration calls with the JSON the Necto panel sends. */
public interface InterceptorHandlers {
    public suspend fun rulesList(input: JsonElement): JsonElement
    public suspend fun rulesSet(input: JsonElement): JsonElement
    public suspend fun rulesRemove(input: JsonElement): JsonElement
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

    public val handlers: InterceptorHandlers = RuleHandlers(store) { loaded.await() }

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
