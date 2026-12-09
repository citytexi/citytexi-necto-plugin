package io.github.citytexi.necto.networkinterceptor

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** An app-supplied [CallReporter] that throws never breaks the call it reports. */
class ReporterFailureTest {
    @Test fun reporterExceptionIsLoggedOnceAndTheCallCompletes() =
        runTest {
            val f = engineFixture(reporter = RecordingReporter(failure = RuntimeException("boom")))
            f.addRule(modifyRule("m", "request", setHeaderOp("X-A", "1")))
            val proceed = assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request()))
            assertEquals("1", proceed.head.headers.value("X-A"))
            assertIs<ResponseDecision.Deliver>(f.core.receiveResponse("c1", response(204)))
            f.core.endCall("c1", CallOutcome.COMPLETED)
            assertEquals(
                listOf(InterceptedCall.State.STARTED, InterceptedCall.State.COMPLETED),
                f.reporter.calls.map { it.state },
            )
            val failures = f.logger.entries.filter { it.second.startsWith("call reporter failed") }
            assertEquals(List(2) { InterceptorLogger.Level.ERROR to "call reporter failed: boom" }, failures)
        }
}
