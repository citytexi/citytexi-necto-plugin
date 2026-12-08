package io.github.citytexi.necto.networkinterceptor

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** [NetworkInterceptorCore.close] stops what a core runs in a scope it made itself, and only that. */
class CoreCloseTest {
    private class CountedConnection : ConnectionState {
        val state = MutableStateFlow(true)
        override val isConnected: StateFlow<Boolean> get() = state
    }

    private class GatedStorage(
        var bytes: ByteArray?,
        private val readGate: CompletableDeferred<Unit>? = null,
    ) : RuleStorage {
        var writes = 0

        override suspend fun read(): ByteArray? {
            readGate?.await()
            return bytes
        }

        override suspend fun write(bytes: ByteArray) {
            writes++
            this.bytes = bytes
        }
    }

    private val stored = """{"formatVersion":1,"rules":[{"rule":${breakpointRule("kept", "request")},"hitCount":2}]}""".encodeToByteArray()

    private suspend fun awaitSubscriptions(
        connection: CountedConnection,
        count: Int,
    ) = withContext(Dispatchers.Default) {
        withTimeout(5_000) { connection.state.subscriptionCount.first { it == count } }
    }

    @Test fun closeStopsTheScopeTheCoreMade() =
        runTest {
            val connection = CountedConnection()
            val core = NetworkInterceptorCore(GatedStorage(null), connection, NetworkInterceptorConfig { startupWaitMilliseconds = 0 })
            awaitSubscriptions(connection, 1)
            core.close()
            // The connection collector ran in the core's own scope: closing ends it instead of leaking it.
            awaitSubscriptions(connection, 0)
            core.close() // idempotent
        }

    @Test fun closeLeavesAnInjectedScopeAlone() =
        runTest {
            val job = Job()
            val scope = CoroutineScope(job + Dispatchers.Default)
            try {
                val connection = CountedConnection()
                val core =
                    NetworkInterceptorCore(
                        GatedStorage(null),
                        connection,
                        NetworkInterceptorConfig {
                            startupWaitMilliseconds = 0
                            this.scope = scope
                        },
                    )
                awaitSubscriptions(connection, 1)
                core.close()
                core.close()
                assertTrue(job.isActive)
                assertEquals(1, connection.state.subscriptionCount.value)
            } finally {
                job.cancel()
            }
        }

    @Test fun callsAfterCloseNeitherHangNorOverwriteUnloadedRules() =
        runTest {
            val readGate = CompletableDeferred<Unit>()
            val storage = GatedStorage(stored, readGate)
            val core = NetworkInterceptorCore(storage, CountedConnection(), NetworkInterceptorConfig { startupWaitMilliseconds = 3_000 })
            core.close()
            withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    assertIs<RequestDecision.Proceed>(core.beginCall("c1", request()))
                    core.endCall("c1", CallOutcome.COMPLETED)
                    core.handlers.rulesSet(json("""{"rule":${modifyRule("new", "request", setHeaderOp("X-A", "a"))}}"""))
                    assertEquals(1, (core.handlers.rulesList(JsonObject(emptyMap())) as JsonObject)["rules"]!!.jsonArray.size)
                }
            }
            // Loading never finished, so the stored file stays as it is.
            assertEquals(0, storage.writes)
            assertContentEquals(stored, storage.bytes)
        }
}
