@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.github.citytexi.necto.networkinterceptor

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The core's scope may be cancelled at any time: calls and handlers never hang and stored rules are never lost. */
class CoreScopeTest {
    private class RecordingStorage(
        var bytes: ByteArray?,
        private val gate: CompletableDeferred<Unit>? = null,
    ) : RuleStorage {
        var writes = 0

        override suspend fun read(): ByteArray? {
            gate?.await()
            return bytes
        }

        override suspend fun write(bytes: ByteArray) {
            writes++
            this.bytes = bytes
        }
    }

    private val stored = """{"formatVersion":1,"rules":[{"rule":${breakpointRule("kept", "request")},"hitCount":2}]}""".encodeToByteArray()

    private fun TestScope.newCore(
        storage: RuleStorage,
        connection: ConnectionState,
        scope: CoroutineScope,
        startupWaitMilliseconds: Long = 0,
    ) = NetworkInterceptorCore(
        storage = storage,
        connection = connection,
        config =
            NetworkInterceptorConfig {
                this.startupWaitMilliseconds = startupWaitMilliseconds
                this.scope = scope
            },
    )

    private suspend fun NetworkInterceptorCore.ruleCount(): Int =
        (handlers.rulesList(JsonObject(emptyMap())) as JsonObject)["rules"]!!.jsonArray.size

    @Test fun scopeCancelledBeforeCreationNeitherHangsNorOverwrites() =
        runTest {
            val storage = RecordingStorage(stored)
            val scope = CoroutineScope(Job().apply { cancel() } + StandardTestDispatcher(testScheduler))
            val core = newCore(storage, FakeConnection(true), scope)
            withTimeout(1_000) {
                assertIs<RequestDecision.Proceed>(core.beginCall("c1", request()))
                core.endCall("c1", CallOutcome.COMPLETED)
                assertEquals(0, core.ruleCount())
                core.handlers.rulesSet(json("""{"rule":${modifyRule("new", "request", setHeaderOp("X-A", "a"))}}"""))
            }
            // The stored file was never read: it must stay as it is.
            assertEquals(0, storage.writes)
            assertContentEquals(stored, storage.bytes)
        }

    @Test fun scopeCancelledBeforeStartupWindowClosesDoesNotHangCalls() =
        runTest {
            val job = Job()
            val scope = CoroutineScope(job + StandardTestDispatcher(testScheduler))
            val core = newCore(RecordingStorage(stored), FakeConnection(false), scope, startupWaitMilliseconds = 3_000)
            runCurrent()
            assertEquals(1, core.ruleCount())
            job.cancel()
            runCurrent()
            // A matching rule while disconnected would wait for the window; with the timer gone the window must be closed.
            val step = withTimeout(10_000) { core.beginCall("c1", request()) }
            assertIs<RequestDecision.Proceed>(step)
            core.endCall("c1", CallOutcome.COMPLETED)
        }

    @Test fun scopeCancelledDuringLoadNeverOverwritesStoredRules() =
        runTest {
            val readGate = CompletableDeferred<Unit>()
            val storage = RecordingStorage(stored, readGate)
            val job = Job()
            val scope = CoroutineScope(job + StandardTestDispatcher(testScheduler))
            val core = newCore(storage, FakeConnection(true), scope)
            runCurrent()
            job.cancel()
            runCurrent()
            withTimeout(1_000) {
                core.handlers.rulesSet(json("""{"rule":${modifyRule("new", "request", setHeaderOp("X-A", "a"))}}"""))
            }
            assertEquals(0, storage.writes)
            assertContentEquals(stored, storage.bytes)
        }
}
