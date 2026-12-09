package io.github.citytexi.necto.networkinterceptor

import io.github.citytexi.necto.networkinterceptor.internal.BreakpointQueue
import io.github.citytexi.necto.networkinterceptor.internal.Gate
import io.github.citytexi.necto.networkinterceptor.internal.PauseResult
import io.github.citytexi.necto.networkinterceptor.internal.PausedSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.TimeSource

@OptIn(ExperimentalCoroutinesApi::class)
class BreakpointQueueTest {
    private class FakeConnection(
        initial: Boolean,
    ) : ConnectionState {
        val state = MutableStateFlow(initial)
        override val isConnected: StateFlow<Boolean> get() = state
    }

    private val base = 1_765_180_800_000L

    private val request: JsonObject =
        parse(
            """
            {"method":"POST","url":"https://api.example.com/orders",
             "headers":[{"name":"Content-Type","value":"application/json"}],
             "body":{"encoding":"utf8","data":"{\"itemId\":42,\"count\":1}","byteCount":23,"isTruncated":false}}
            """.trimIndent(),
        )

    private val requestSnapshot = PausedSnapshot("request", requestBodyEditable = true, responseBodyEditable = false)

    private class Fixture(
        val queue: BreakpointQueue,
        val connection: FakeConnection,
        val wall: WallClock,
    )

    /** Follows virtual time; [offset] simulates the user changing the device clock. */
    private class WallClock(
        private val scope: TestScope,
        private val base: Long,
    ) : Clock {
        var offset = 0L

        override fun nowEpochMilliseconds(): Long = base + scope.testScheduler.currentTime + offset
    }

    private fun TestScope.fixture(
        connected: Boolean = true,
        timeoutMilliseconds: Long = 30_000,
    ): Fixture {
        val connection = FakeConnection(connected)
        val clock = WallClock(this, base)
        val gate = Gate(connection, 0, backgroundScope)
        return Fixture(BreakpointQueue(clock, testScheduler.timeSource, timeoutMilliseconds, gate), connection, clock)
    }

    private fun TestScope.collect(queue: BreakpointQueue): MutableList<JsonObject> {
        val events = mutableListOf<JsonObject>()
        backgroundScope.launch { queue.observe().collect { events += it.jsonObject } }
        runCurrent()
        return events
    }

    private fun TestScope.startPause(queue: BreakpointQueue) = async { queue.pause("rule-1", "request", request, null, requestSnapshot) }

    private fun pausedId(event: JsonObject): String = (event["intercept"]!!.jsonObject["id"] as JsonPrimitive).content

    private fun ended(
        id: String,
        reason: String,
    ): JsonObject = parse("""{"type":"ended","interceptId":"$id","reason":"$reason"}""")

    @Test fun pausedEventHasContractShape() =
        runTest {
            val f = fixture()
            val events = collect(f.queue)
            startPause(f.queue)
            runCurrent()
            assertEquals(1, events.size)
            val event = events[0]
            assertEquals(setOf("type", "intercept"), event.keys)
            assertEquals(JsonPrimitive("paused"), event["type"])
            val intercept = event["intercept"]!!.jsonObject
            assertEquals(
                setOf("id", "ruleId", "target", "pausedAtMilliseconds", "deadlineAtMilliseconds", "remainingMilliseconds", "request"),
                intercept.keys,
            )
            assertTrue(pausedId(event).isNotEmpty())
            assertEquals(JsonPrimitive("rule-1"), intercept["ruleId"])
            assertEquals(JsonPrimitive("request"), intercept["target"])
            assertEquals(JsonPrimitive(base), intercept["pausedAtMilliseconds"])
            assertEquals(JsonPrimitive(base + 30_000), intercept["deadlineAtMilliseconds"])
            assertEquals(JsonPrimitive(30_000L), intercept["remainingMilliseconds"])
            assertEquals(request, intercept["request"])
        }

    @Test fun responsePauseCarriesResponse() =
        runTest {
            val f = fixture()
            val events = collect(f.queue)
            val response = parse("""{"status":200,"headers":[],"bodyUnavailable":"streamingBody"}""")
            async { f.queue.pause("rule-2", "response", request, response, PausedSnapshot("response", false, false)) }
            runCurrent()
            val intercept = events.single()["intercept"]!!.jsonObject
            assertEquals(JsonPrimitive("response"), intercept["target"])
            assertEquals(response, intercept["response"])
        }

    @Test fun pauseIdsAreDistinct() =
        runTest {
            val f = fixture()
            val events = collect(f.queue)
            startPause(f.queue)
            startPause(f.queue)
            runCurrent()
            assertEquals(2, events.map { pausedId(it) }.toSet().size)
        }

    @Test fun timeoutEndsOriginalAfter30000ms() =
        runTest {
            val f = fixture()
            val events = collect(f.queue)
            val result = startPause(f.queue)
            runCurrent()
            val id = pausedId(events[0])
            advanceTimeBy(29_999)
            runCurrent()
            assertFalse(result.isCompleted)
            advanceTimeBy(1)
            runCurrent()
            val original = assertIs<PauseResult.Original>(result.await())
            assertEquals("timeout", original.reason)
            assertEquals(ended(id, "timeout"), events.last())
            assertEquals(30_000, currentTime)
        }

    @Test fun resumeContinueWithEditReturnsEdit() =
        runTest {
            val f = fixture()
            val events = collect(f.queue)
            val result = startPause(f.queue)
            runCurrent()
            val id = pausedId(events[0])
            val edit = parse("""{"headers":[{"name":"X-A","value":"1"}]}""")
            val out =
                f.queue.resume(
                    JsonObject(
                        mapOf(
                            "interceptId" to JsonPrimitive(id),
                            "action" to JsonPrimitive("continue"),
                            "request" to edit,
                        ),
                    ),
                )
            assertEquals(parse("""{"resumed":true}"""), out)
            val cont = assertIs<PauseResult.Continue>(result.await())
            assertEquals(edit, cont.requestEdit)
            assertNull(cont.responseEdit)
            runCurrent()
            assertEquals(ended(id, "resumed"), events.last())
        }

    @Test fun resumeAbortEndsAborted() =
        runTest {
            val f = fixture()
            val events = collect(f.queue)
            val result = startPause(f.queue)
            runCurrent()
            val id = pausedId(events[0])
            f.queue.resume(parse("""{"interceptId":"$id","action":"abort"}"""))
            assertIs<PauseResult.Abort>(result.await())
            runCurrent()
            assertEquals(ended(id, "aborted"), events.last())
        }

    @Test fun secondResumeIsAlreadyEnded() =
        runTest {
            val f = fixture()
            val events = collect(f.queue)
            startPause(f.queue)
            runCurrent()
            val id = pausedId(events[0])
            f.queue.resume(parse("""{"interceptId":"$id","action":"continue"}"""))
            val second = f.queue.resume(parse("""{"interceptId":"$id","action":"abort"}"""))
            assertEquals(parse("""{"resumed":false,"reason":"alreadyEnded"}"""), second)
        }

    @Test fun unknownIdIsNotFound() =
        runTest {
            val f = fixture()
            val out = f.queue.resume(parse("""{"interceptId":"nope","action":"continue"}"""))
            assertEquals(parse("""{"resumed":false,"reason":"notFound"}"""), out)
        }

    @Test fun endedOwnIdStaysAlreadyEndedAfterManyPauses() =
        runTest {
            val f = fixture()
            val events = collect(f.queue)
            repeat(1100) {
                startPause(f.queue)
                runCurrent()
                val id = pausedId(events.last())
                f.queue.resume(parse("""{"interceptId":"$id","action":"continue"}"""))
                runCurrent()
            }
            val first = pausedId(events.first())
            assertEquals(
                parse("""{"resumed":false,"reason":"alreadyEnded"}"""),
                f.queue.resume(parse("""{"interceptId":"$first","action":"continue"}""")),
            )
            val foreign =
                "c4d3e2f1-a0b9-4c8d-8e7f-6a5b4c3d2e1f".takeIf { !it.startsWith(first.substring(0, 8)) }
                    ?: "00000000-a0b9-4c8d-8e7f-6a5b4c3d2e1f"
            assertEquals(
                parse("""{"resumed":false,"reason":"notFound"}"""),
                f.queue.resume(parse("""{"interceptId":"$foreign","action":"continue"}""")),
            )
        }

    @Test fun invalidInputForUnknownIdThrows() =
        runTest {
            val f = fixture()
            assertFailsWith<InvalidInputException> { f.queue.resume(parse("""{"interceptId":"nope","action":"skip"}""")) }
            assertFailsWith<InvalidInputException> { f.queue.resume(parse("""{"interceptId":"nope"}""")) }
            val big = "a".repeat(INPUT_BYTE_LIMIT)
            assertFailsWith<InvalidInputException> {
                f.queue.resume(parse("""{"interceptId":"nope","action":"continue","pad":"$big"}"""))
            }
        }

    @Test fun noTimeoutEndedAfterResume() =
        runTest {
            val f = fixture()
            val events = collect(f.queue)
            startPause(f.queue)
            runCurrent()
            val id = pausedId(events[0])
            f.queue.resume(parse("""{"interceptId":"$id","action":"continue"}"""))
            advanceTimeBy(31_000)
            runCurrent()
            assertEquals(listOf(ended(id, "resumed")), events.drop(1))
        }

    @Test fun noTimeoutEndedAfterCancel() =
        runTest {
            val f = fixture()
            val events = collect(f.queue)
            val job = launch { f.queue.pause("rule-1", "request", request, null, requestSnapshot) }
            runCurrent()
            val id = pausedId(events[0])
            job.cancel()
            advanceTimeBy(31_000)
            runCurrent()
            assertEquals(listOf(ended(id, "cancelled")), events.drop(1))
        }

    @Test fun missingInterceptIdIsInvalidInput() =
        runTest {
            val f = fixture()
            assertFailsWith<InvalidInputException> { f.queue.resume(parse("""{"action":"continue"}""")) }
        }

    @Test fun rejectedResumeKeepsWaiting() =
        runTest {
            val f = fixture()
            val events = collect(f.queue)
            val result = startPause(f.queue)
            runCurrent()
            val id = pausedId(events[0])
            assertFailsWith<InvalidInputException> {
                f.queue.resume(parse("""{"interceptId":"$id","action":"continue","response":{"status":503}}"""))
            }
            runCurrent()
            assertFalse(result.isCompleted)
            assertEquals(1, events.size)
            assertEquals(parse("""{"resumed":true}"""), f.queue.resume(parse("""{"interceptId":"$id","action":"continue"}""")))
            assertIs<PauseResult.Continue>(result.await())
        }

    @Test fun disconnectEndsOriginalDisconnected() =
        runTest {
            val f = fixture()
            val events = collect(f.queue)
            val result = startPause(f.queue)
            runCurrent()
            val id = pausedId(events[0])
            f.connection.state.value = false
            runCurrent()
            val original = assertIs<PauseResult.Original>(result.await())
            assertEquals("disconnected", original.reason)
            assertEquals(ended(id, "disconnected"), events.last())
            assertEquals(
                parse("""{"resumed":false,"reason":"alreadyEnded"}"""),
                f.queue.resume(parse("""{"interceptId":"$id","action":"continue"}""")),
            )
        }

    @Test fun disconnectAndReconnectBeforeWatcherStillEndsDisconnected() =
        runTest {
            val f = fixture()
            val events = collect(f.queue)
            val result = startPause(f.queue)
            runCurrent()
            f.connection.state.value = false
            runCurrent()
            f.connection.state.value = true
            runCurrent()
            assertEquals("disconnected", assertIs<PauseResult.Original>(result.await()).reason)
            assertEquals(JsonPrimitive("disconnected"), events.last()["reason"])
        }

    @Test fun pauseWhileDisconnectedEndsImmediately() =
        runTest {
            val f = fixture(connected = false)
            val result = startPause(f.queue)
            runCurrent()
            assertEquals("disconnected", assertIs<PauseResult.Original>(result.await()).reason)
            assertEquals(0, currentTime)
        }

    @Test fun cancelWhilePausedEndsCancelled() =
        runTest {
            val f = fixture()
            val events = collect(f.queue)
            var rethrown = false
            val job =
                launch {
                    try {
                        f.queue.pause("rule-1", "request", request, null, requestSnapshot)
                    } catch (e: CancellationException) {
                        rethrown = true
                        throw e
                    }
                }
            runCurrent()
            val id = pausedId(events[0])
            job.cancel()
            runCurrent()
            assertTrue(job.isCancelled)
            assertTrue(rethrown)
            assertEquals(ended(id, "cancelled"), events.last())
            assertEquals(
                parse("""{"resumed":false,"reason":"alreadyEnded"}"""),
                f.queue.resume(parse("""{"interceptId":"$id","action":"continue"}""")),
            )
        }

    @Test fun lateSubscriberGetsPendingWithRemeasuredRemaining() =
        runTest {
            val f = fixture()
            startPause(f.queue)
            runCurrent()
            advanceTimeBy(10_000)
            runCurrent()
            val events = collect(f.queue)
            assertEquals(1, events.size)
            val intercept = events[0]["intercept"]!!.jsonObject
            assertEquals(JsonPrimitive(20_000L), intercept["remainingMilliseconds"])
            assertEquals(JsonPrimitive(base), intercept["pausedAtMilliseconds"])
        }

    /** Remaining time is measured on a monotonic clock; deadlineAt is the wall clock now plus that remaining time. */
    @Test fun wallClockChangeDoesNotChangeRemaining() =
        runTest {
            val f = fixture()
            startPause(f.queue)
            runCurrent()
            advanceTimeBy(10_000)
            runCurrent()
            for (offset in listOf(-3_600_000L, 3_600_000L)) {
                f.wall.offset = offset
                val intercept = collect(f.queue).single()["intercept"]!!.jsonObject
                assertEquals(JsonPrimitive(20_000L), intercept["remainingMilliseconds"], "offset $offset")
                assertEquals(JsonPrimitive(f.wall.nowEpochMilliseconds() + 20_000), intercept["deadlineAtMilliseconds"], "offset $offset")
                assertEquals(JsonPrimitive(base), intercept["pausedAtMilliseconds"])
            }
        }

    @Test fun hugeTimeoutDoesNotOverflowTheDeadline() =
        runTest {
            val f = fixture(timeoutMilliseconds = Long.MAX_VALUE)
            val events = collect(f.queue)
            startPause(f.queue)
            runCurrent()
            advanceTimeBy(1_000)
            val intercept = events.single()["intercept"]!!.jsonObject
            assertEquals(JsonPrimitive(Long.MAX_VALUE), intercept["deadlineAtMilliseconds"])
            assertEquals(JsonPrimitive(Long.MAX_VALUE), intercept["remainingMilliseconds"])
            val late = collect(f.queue).single()["intercept"]!!.jsonObject
            assertEquals(JsonPrimitive(Long.MAX_VALUE - 1_000), late["remainingMilliseconds"])
            assertEquals(JsonPrimitive(Long.MAX_VALUE), late["deadlineAtMilliseconds"])
            // The pause never times out on its own; end it so the test finishes.
            f.queue.resume(parse("""{"interceptId":"${pausedId(events[0])}","action":"continue"}"""))
        }

    @Test fun endedPausesAreNotInSnapshot() =
        runTest {
            val f = fixture()
            val first = collect(f.queue)
            startPause(f.queue)
            runCurrent()
            f.queue.resume(parse("""{"interceptId":"${pausedId(first[0])}","action":"continue"}"""))
            runCurrent()
            assertTrue(collect(f.queue).isEmpty())
        }

    @Test fun subscribeAndPauseTogetherDeliverPausedOnce() =
        runTest {
            val f = fixture()
            val events = mutableListOf<JsonObject>()
            backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { f.queue.observe().collect { events += it.jsonObject } }
            startPause(f.queue)
            runCurrent()
            assertEquals(1, events.count { it["type"] == JsonPrimitive("paused") })
        }

    @Test fun concurrentSubscribeAndPauseNeverDuplicateOrMiss() =
        runTest {
            withContext(Dispatchers.Default) {
                repeat(200) {
                    val scope = CoroutineScope(Dispatchers.Default + Job())
                    try {
                        val gate = Gate(FakeConnection(true), 0, scope)
                        val queue = BreakpointQueue(Clock.System, TimeSource.Monotonic, 30_000, gate)
                        // The observer and the pause start at the same time on different threads.
                        val observed =
                            scope.async {
                                queue.observe().takeWhile { it.jsonObject["type"] != JsonPrimitive("ended") }.toList()
                            }
                        val paused = scope.async { queue.pause("rule-1", "request", request, null, requestSnapshot) }
                        withTimeout(5_000) { gate.subscriberCount.first { it > 0 } }
                        val id = pausedId(withTimeout(5_000) { queue.observe().first() }.jsonObject)
                        queue.resume(parse("""{"interceptId":"$id","action":"continue"}"""))
                        paused.await()
                        // Ending is broadcast before the call completes, so a new snapshot is already empty.
                        assertNull(withTimeoutOrNull(1) { queue.observe().first() })
                        val seen = withTimeout(5_000) { observed.await() }
                        assertEquals(listOf(id), seen.map { pausedId(it.jsonObject) })
                    } finally {
                        scope.cancel()
                    }
                }
            }
        }

    @Test fun twoSubscribersGetSameEvents() =
        runTest {
            val f = fixture()
            val a = collect(f.queue)
            val b = collect(f.queue)
            startPause(f.queue)
            runCurrent()
            f.queue.resume(parse("""{"interceptId":"${pausedId(a[0])}","action":"continue"}"""))
            runCurrent()
            assertEquals(2, a.size)
            assertEquals(a, b)
        }

    @Test fun coreHandlersRouteIntercepts() =
        runTest {
            val core = NetworkInterceptorCore(MemoryStorage(), FakeConnection(true), NetworkInterceptorConfig { scope = backgroundScope })
            val out = core.handlers.interceptsResume(parse("""{"interceptId":"nope","action":"continue"}"""))
            assertEquals(parse("""{"resumed":false,"reason":"notFound"}"""), out)
            assertFailsWith<InvalidInputException> { core.handlers.interceptsResume(JsonPrimitive(1)) }
            assertFailsWith<InvalidInputException> { core.handlers.interceptsObserve(JsonPrimitive(1)) }
            val events = mutableListOf<JsonObject>()
            backgroundScope.launch { core.handlers.interceptsObserve(JsonObject(emptyMap())).collect { events += it.jsonObject } }
            runCurrent()
            assertTrue(events.isEmpty())
        }

    private class MemoryStorage : RuleStorage {
        override suspend fun read(): ByteArray? = null

        override suspend fun write(bytes: ByteArray) {
            // These tests never read back what was saved.
        }
    }

    private fun parse(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject
}
