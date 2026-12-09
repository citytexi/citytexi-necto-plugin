package io.github.citytexi.necto.networkinterceptor

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertSame

/** Adapters log through [NetworkInterceptorCore.logger], the app's logger. */
class CoreLoggerTest {
    private val connection =
        object : ConnectionState {
            override val isConnected: StateFlow<Boolean> = MutableStateFlow(false)
        }
    private val storage =
        object : RuleStorage {
            override suspend fun read(): ByteArray? = null

            override suspend fun write(bytes: ByteArray) {
                // These tests never read back what was saved.
            }
        }

    @Test fun coreHandsOnTheConfiguredLogger() =
        runTest {
            val logger =
                object : InterceptorLogger {
                    override fun log(
                        level: InterceptorLogger.Level,
                        message: String,
                    ) {
                        // Only its identity is checked: core.logger must be this object.
                    }
                }
            val core =
                NetworkInterceptorCore(
                    storage,
                    connection,
                    NetworkInterceptorConfig {
                        this.logger = logger
                        scope = backgroundScope
                    },
                )
            assertSame(logger, core.logger)
        }

    @Test fun withoutALoggerTheCoreHandsOnNone() =
        runTest {
            val core = NetworkInterceptorCore(storage, connection, NetworkInterceptorConfig { scope = backgroundScope })
            assertSame(InterceptorLogger.None, core.logger)
        }
}
