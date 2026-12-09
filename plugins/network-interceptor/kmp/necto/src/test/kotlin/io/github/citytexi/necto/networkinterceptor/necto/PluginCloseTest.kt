package io.github.citytexi.necto.networkinterceptor.necto

import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** [NetworkInterceptorPlugin.close] cancels the scope the plugin made (and with it the core's work), only that one. */
class PluginCloseTest {
    private fun plugin(
        config: NetworkInterceptorConfig,
        seen: (CoroutineScope) -> Unit,
    ) = NetworkInterceptorPlugin(
        storage = MemoryRuleStorage(),
        connection = { scope ->
            seen(scope)
            FakeConnection(true)
        },
        config = config,
        reporting = null,
        defaultLogger = InterceptorLogger.None,
    )

    @Test fun closeCancelsTheScopeThePluginMade() {
        var scope: CoroutineScope? = null
        val plugin = plugin(NetworkInterceptorConfig { startupWaitMilliseconds = 0 }) { scope = it }
        val job = assertNotNull(assertNotNull(scope).coroutineContext[Job])
        assertTrue(job.isActive)
        plugin.close()
        assertTrue(job.isCancelled)
        plugin.close() // idempotent
    }

    @Test fun closeLeavesAnInjectedScopeAlone() =
        runTest {
            var scope: CoroutineScope? = null
            val plugin = plugin(NetworkInterceptorConfig { this.scope = backgroundScope }) { scope = it }
            plugin.close()
            assertTrue(assertNotNull(assertNotNull(scope).coroutineContext[Job]).isActive)
        }
}
