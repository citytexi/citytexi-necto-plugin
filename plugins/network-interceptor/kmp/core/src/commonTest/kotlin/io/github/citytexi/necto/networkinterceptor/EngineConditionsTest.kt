package io.github.citytexi.necto.networkinterceptor

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Contract section 2 apply conditions, section 6 hits, section 8 reporting and cancellation. */
@OptIn(ExperimentalCoroutinesApi::class)
class EngineConditionsTest {
    @Test fun disconnectedWithoutMatchingRuleProceedsAtOnce() =
        runTest {
            val f = engineFixture(connected = false, startupWaitMilliseconds = 3_000)
            f.addRule(modifyRule("other", "request", setHeaderOp("X-A", "1"), url = "https://other.example.com/*"))
            val head = request()
            val call = async { f.core.beginCall("c1", head) }
            runCurrent()
            assertTrue(call.isCompleted)
            val proceed = assertIs<RequestDecision.Proceed>(call.await())
            assertSame(head, proceed.head)
            assertSame(BodyChoice.Unchanged, proceed.body)
        }

    @Test fun disconnectedAfterWindowProceedsAtOnce() =
        runTest {
            val f = engineFixture(connected = false, startupWaitMilliseconds = 0)
            f.addRule(modifyRule("m", "request", setHeaderOp("X-A", "1")))
            val head = request()
            val proceed = assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", head))
            assertSame(head, proceed.head)
            assertEquals(0, f.hitCount("m"))
        }

    @Test fun matchingRuleWaitsInWindowAndAppliesOnConnect() =
        runTest {
            val f = engineFixture(connected = false, startupWaitMilliseconds = 3_000)
            f.addRule(modifyRule("m", "request", setHeaderOp("X-A", "1")))
            val call = async { f.core.beginCall("c1", request()) }
            advanceTimeBy(1_000)
            assertFalse(call.isCompleted)
            f.connection.state.value = true
            runCurrent()
            val proceed = assertIs<RequestDecision.Proceed>(call.await())
            assertEquals("1", proceed.head.headers.value("X-A"))
            assertEquals(1, f.hitCount("m"))
        }

    @Test fun windowCloseProceedsWithoutRulesAndLogsOnce() =
        runTest {
            val f = engineFixture(connected = false, startupWaitMilliseconds = 3_000)
            f.addRule(modifyRule("m", "request", setHeaderOp("X-A", "1")))
            val head = request()
            val call = async { f.core.beginCall("c1", head) }
            advanceTimeBy(2_999)
            assertFalse(call.isCompleted)
            advanceTimeBy(2)
            val proceed = assertIs<RequestDecision.Proceed>(call.await())
            assertSame(head, proceed.head)
            assertEquals(1, f.logger.lines.size)
            assertEquals(0, f.hitCount("m"))
            f.core.endCall("c1", CallOutcome.COMPLETED)
            assertTrue(f.reporter.calls.isEmpty())
        }

    @Test fun responseStageDisconnectedDeliversOriginal() =
        runTest {
            val f = engineFixture()
            f.addRule(modifyRule("req", "request", setHeaderOp("X-A", "1")))
            f.addRule(modifyRule("res", "response", setHeaderOp("X-B", "1")))
            assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request()))
            f.connection.state.value = false
            val head = response()
            val deliver = assertIs<ResponseDecision.Deliver>(f.core.receiveResponse("c1", head))
            assertSame(head, deliver.head)
            assertSame(BodyChoice.Unchanged, deliver.body)
            assertEquals(1, f.hitCount("req"))
            assertEquals(0, f.hitCount("res"))
        }

    @Test fun responseRulesApplyWhenConnectedOnlyAtResponse() =
        runTest {
            val f = engineFixture(connected = false)
            f.addRule(modifyRule("res", "response", setHeaderOp("X-B", "1")))
            assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request()))
            f.connection.state.value = true
            val deliver = assertIs<ResponseDecision.Deliver>(f.core.receiveResponse("c1", response()))
            assertEquals("1", deliver.head.headers.value("X-B"))
        }

    @Test fun breakpointWithoutSubscriberPassesAndKeepsRemaining() =
        runTest {
            val f = engineFixture()
            f.addRule(breakpointRule("bp", "request", remaining = 1))
            val head = request()
            val proceed = assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", head))
            assertSame(head, proceed.head)
            assertEquals(0, f.hitCount("bp"))
            assertEquals(1L, f.remaining("bp"))
        }

    @Test fun cancelWhilePausedEndsCancelled() =
        runTest {
            val f = engineFixture()
            f.addRule(breakpointRule("bp", "response", remaining = 2))
            val events = observe(f)
            val job =
                launch {
                    f.core.beginCall("c1", request())
                    f.core.receiveResponse("c1", response())
                }
            runCurrent()
            assertEquals("paused", (events.single()["type"] as JsonPrimitive).content)
            job.cancel()
            f.core.endCall("c1", CallOutcome.CANCELLED)
            runCurrent()
            assertEquals(json("""{"type":"ended","interceptId":"${pausedId(events[0])}","reason":"cancelled"}"""), events[1])
            assertEquals(2, events.size)
            assertEquals(1, f.hitCount("bp"))
            assertEquals(1L, f.remaining("bp"))
        }

    @Test fun endCallCancelledEndsPauseEvenBeforeCoroutineIsCancelled() =
        runTest {
            val f = engineFixture()
            f.addRule(breakpointRule("bp", "response"))
            val events = observe(f)
            assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request()))
            val call = async { f.core.receiveResponse("c1", response()) }
            runCurrent()
            f.core.endCall("c1", CallOutcome.CANCELLED)
            runCurrent()
            assertEquals(json("""{"type":"ended","interceptId":"${pausedId(events[0])}","reason":"cancelled"}"""), events[1])
            assertIs<ResponseDecision.Fail>(call.await())
            assertEquals(1, f.hitCount("bp"))
        }

    /** The caller's own cancellation during a pause propagates: the stage does not turn it into a `Fail` decision. */
    @Test fun callerCancelWhilePausedRethrows() =
        runTest {
            val f = engineFixture()
            f.addRule(breakpointRule("bp", "response"))
            val events = observe(f)
            assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request()))
            var returned = false
            val job =
                launch {
                    f.core.receiveResponse("c1", response())
                    returned = true
                }
            runCurrent()
            assertEquals("paused", (events.single()["type"] as JsonPrimitive).content)
            job.cancel()
            runCurrent()
            assertTrue(job.isCompleted)
            assertFalse(returned)
            f.core.endCall("c1", CallOutcome.CANCELLED)
        }

    @Test fun reporterGetsStartedThenCompletedForHitCall() =
        runTest {
            val f = engineFixture()
            f.addRule(modifyRule("m", "request", setHeaderOp("X-A", "1")))
            assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request()))
            assertEquals(1, f.reporter.calls.size)
            val started = f.reporter.calls[0]
            assertEquals(InterceptedCall.State.STARTED, started.state)
            assertEquals("c1", started.id)
            assertEquals("1", started.requestHeaders.value("X-A"))
            assertNull(started.status)
            assertIs<ResponseDecision.Deliver>(f.core.receiveResponse("c1", response(204)))
            assertEquals(1, f.reporter.calls.size)
            f.core.endCall("c1", CallOutcome.COMPLETED)
            assertEquals(2, f.reporter.calls.size)
            val completed = f.reporter.calls[1]
            assertEquals(InterceptedCall.State.COMPLETED, completed.state)
            assertEquals(204, completed.status)
            assertEquals(BASE_TIME, completed.startedAtMilliseconds)
        }

    @Test fun startedReportHasNoResponseFields() =
        runTest {
            val f = engineFixture()
            f.addRule(modifyRule("m", "request", setHeaderOp("X-A", "1")))
            assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request()))
            val started = f.reporter.calls.single()
            assertEquals(InterceptedCall.State.STARTED, started.state)
            assertNull(started.status)
            assertTrue(started.responseHeaders.isEmpty())
            assertNull(started.responseBody)
            assertNull(started.durationMilliseconds)
            assertIs<ResponseDecision.Deliver>(f.core.receiveResponse("c1", response(201, listOf(header("X-R", "r")))))
            f.core.endCall("c1", CallOutcome.COMPLETED)
            val completed = f.reporter.calls.last()
            assertEquals(InterceptedCall.State.COMPLETED, completed.state)
            assertEquals(201, completed.status)
            assertEquals("r", completed.responseHeaders.value("X-R"))
            assertEquals(0L, completed.durationMilliseconds)
        }

    /** Contract section 8: the duration is elapsed time, so a device clock change during the call does not move it. */
    @Test fun reportedDurationIgnoresWallClockChanges() =
        runTest {
            val f = engineFixture()
            f.addRule(modifyRule("m", "request", setHeaderOp("X-A", "1")))
            assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request()))
            advanceTimeBy(500)
            f.wall.offsetMilliseconds = -3_600_000 // the user set the clock back an hour
            assertIs<ResponseDecision.Deliver>(f.core.receiveResponse("c1", response(204)))
            f.core.endCall("c1", CallOutcome.COMPLETED)
            val completed = f.reporter.calls.last()
            assertEquals(BASE_TIME, completed.startedAtMilliseconds)
            assertEquals(500L, completed.durationMilliseconds)
        }

    @Test fun reporterGetsFailedForAbortedCall() =
        runTest {
            val f = engineFixture()
            f.addRule(breakpointRule("bp", "request"))
            val events = observe(f)
            val call = async { f.core.beginCall("c1", request()) }
            runCurrent()
            f.core.handlers.interceptsResume(json("""{"interceptId":"${pausedId(events[0])}","action":"abort"}"""))
            assertIs<RequestDecision.Fail>(call.await())
            f.core.endCall("c1", CallOutcome.FAILED)
            assertEquals(listOf(InterceptedCall.State.STARTED, InterceptedCall.State.FAILED), f.reporter.calls.map { it.state })
        }

    @Test fun reporterIsNotCalledForCallWithoutHit() =
        runTest {
            val f = engineFixture()
            f.addRule(modifyRule("other", "request", setHeaderOp("X-A", "1"), url = "https://other.example.com/*"))
            assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request()))
            assertIs<ResponseDecision.Deliver>(f.core.receiveResponse("c1", response()))
            f.core.endCall("c1", CallOutcome.COMPLETED)
            assertTrue(f.reporter.calls.isEmpty())
        }

    @Test fun responseOnlyHitIsReportedTwice() =
        runTest {
            val f = engineFixture()
            f.addRule(modifyRule("res", "response", setHeaderOp("X-B", "1")))
            assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request()))
            assertTrue(f.reporter.calls.isEmpty())
            assertIs<ResponseDecision.Deliver>(f.core.receiveResponse("c1", response()))
            f.core.endCall("c1", CallOutcome.COMPLETED)
            assertEquals(listOf(InterceptedCall.State.STARTED, InterceptedCall.State.COMPLETED), f.reporter.calls.map { it.state })
            assertEquals(
                "1",
                f.reporter.calls[1]
                    .responseHeaders
                    .value("X-B"),
            )
        }
}
