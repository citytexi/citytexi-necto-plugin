@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.github.citytexi.necto.networkinterceptor

import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame

/** Contract section 6 apply order: request modify, request breakpoint, mock, response modify, response breakpoint. */
class EngineOrderTest {
    @Test fun requestModifiesApplyAllInListOrder() =
        runTest {
            val f = engineFixture()
            f.addRule(modifyRule("a", "request", setHeaderOp("X-Order", "first")))
            f.addRule(
                modifyRule(
                    "b",
                    "request",
                    """[{"op":"setHeader","name":"X-Order","value":"second"},{"op":"setHeader","name":"X-B","value":"b"}]""",
                ),
            )
            val step = f.core.beginCall("c1", request())
            val proceed = assertIs<RequestDecision.Proceed>(step)
            assertEquals("second", proceed.head.headers.value("X-Order"))
            assertEquals("b", proceed.head.headers.value("X-B"))
            assertSame(BodyChoice.Unchanged, proceed.body)
            assertEquals(1, f.hitCount("a"))
            assertEquals(1, f.hitCount("b"))
        }

    @Test fun requestBreakpointShowsStageOneResult() =
        runTest {
            val f = engineFixture()
            f.addRule(modifyRule("m", "request", setHeaderOp("X-Stage", "one")))
            f.addRule(breakpointRule("bp", "request"))
            val events = observe(f)
            val call = async { f.core.beginCall("c1", request()) }
            runCurrent()
            val intercept = events.single()["intercept"]!!.jsonObject
            val headers = intercept["request"]!!.jsonObject["headers"]!!.jsonArray
            assertEquals(json("""{"name":"X-Stage","value":"one"}"""), headers.single())
            f.core.handlers.interceptsResume(json("""{"interceptId":"${pausedId(events[0])}","action":"continue"}"""))
            val proceed = assertIs<RequestDecision.Proceed>(call.await())
            assertEquals("one", proceed.head.headers.value("X-Stage"))
            assertEquals(1, f.hitCount("bp"))
        }

    @Test fun onlyFirstMatchingMockIsUsed() =
        runTest {
            val f = engineFixture()
            f.addRule(mockRule("first", 201, """{"n":1}"""))
            f.addRule(mockRule("second", 202, """{"n":2}"""))
            val respond = assertIs<RequestDecision.Respond>(f.core.beginCall("c1", request()))
            assertEquals(201, respond.status)
            assertEquals("""{"n":1}""", respond.bytes!!.decodeToString())
            assertEquals("application/json", respond.headers.value("Content-Type"))
            assertEquals(1, f.hitCount("first"))
            assertEquals(0, f.hitCount("second"))
        }

    @Test fun responseModifyAppliesToMockResponse() =
        runTest {
            val f = engineFixture()
            f.addRule(mockRule("mock", 200, """{"n":1}"""))
            f.addRule(modifyRule("status", "response", """[{"op":"setStatus","value":418}]"""))
            val respond = assertIs<RequestDecision.Respond>(f.core.beginCall("c1", request()))
            val deliver = f.core.receiveResponse("c1", response(respond.status, respond.headers, BodyPresence.READABLE))
            val decision = assertIs<ResponseDecision.Deliver>(deliver)
            assertEquals(418, decision.head.status)
            assertSame(BodyChoice.Unchanged, decision.body)
            assertEquals(1, f.hitCount("status"))
        }

    @Test fun abortAtRequestBreakpointSkipsLaterStages() =
        runTest {
            val f = engineFixture()
            f.addRule(breakpointRule("bp", "request"))
            f.addRule(mockRule("mock", 200))
            val events = observe(f)
            val call = async { f.core.beginCall("c1", request()) }
            runCurrent()
            f.core.handlers.interceptsResume(json("""{"interceptId":"${pausedId(events[0])}","action":"abort"}"""))
            assertIs<RequestDecision.Fail>(call.await())
            assertEquals(1, f.hitCount("bp"))
            assertEquals(0, f.hitCount("mock"))
        }

    /** Contract section 2: rules apply only while Necto is connected, so a `disconnected` ending skips the mock. */
    @Test fun disconnectedRequestBreakpointSkipsLaterStages() =
        runTest {
            val f = engineFixture()
            f.addRule(modifyRule("m", "request", setHeaderOp("X-Stage", "one")))
            f.addRule(breakpointRule("bp", "request"))
            f.addRule(mockRule("mock", 200))
            val events = observe(f)
            val call = async { f.core.beginCall("c1", request()) }
            runCurrent()
            assertEquals(1, events.size)
            f.connection.state.value = false
            runCurrent()
            val proceed = assertIs<RequestDecision.Proceed>(call.await())
            // The modify applied while connected stays: the call goes on with the paused values.
            assertEquals("one", proceed.head.headers.value("X-Stage"))
            f.connection.state.value = true
            assertEquals(0, f.hitCount("mock"))
            assertEquals(1, f.hitCount("bp"))
        }

    /** A `timeout` ending happens while connected: later request stages still apply. */
    @Test fun timedOutRequestBreakpointStillMocks() =
        runTest {
            val f = engineFixture()
            f.addRule(breakpointRule("bp", "request"))
            f.addRule(mockRule("mock", 201))
            observe(f)
            val call = async { f.core.beginCall("c1", request()) }
            runCurrent()
            advanceTimeBy(30_001)
            val respond = assertIs<RequestDecision.Respond>(call.await())
            assertEquals(201, respond.status)
            assertEquals(1, f.hitCount("mock"))
        }

    @Test fun laterStagesMatchTheOriginalRequest() =
        runTest {
            val f = engineFixture()
            f.addRule(breakpointRule("bp", "request"))
            // Would match only the edited request: must not be used.
            f.addRule(mockRule("edited", 500, url = "https://other.example.com/x", urlType = "exact"))
            f.addRule(mockRule("original", 200, url = USERS_URL, urlType = "exact"))
            val events = observe(f)
            val call = async { f.core.beginCall("c1", request()) }
            runCurrent()
            f.core.handlers.interceptsResume(
                json(
                    """{"interceptId":"${pausedId(
                        events[0],
                    )}","action":"continue","request":{"method":"POST","url":"https://other.example.com/x"}}""",
                ),
            )
            val respond = assertIs<RequestDecision.Respond>(call.await())
            assertEquals(200, respond.status)
            assertEquals(0, f.hitCount("edited"))
            assertEquals(1, f.hitCount("original"))
        }

    @Test fun editedUrlAndMethodReachTheProceedHead() =
        runTest {
            val f = engineFixture()
            f.addRule(breakpointRule("bp", "request"))
            val events = observe(f)
            val call = async { f.core.beginCall("c1", request()) }
            runCurrent()
            f.core.handlers.interceptsResume(
                json(
                    """{"interceptId":"${pausedId(
                        events[0],
                    )}","action":"continue","request":{"method":"POST","url":"https://other.example.com/x"}}""",
                ),
            )
            val proceed = assertIs<RequestDecision.Proceed>(call.await())
            assertEquals("POST", proceed.head.method)
            assertEquals("https://other.example.com/x", proceed.head.url)
        }

    @Test fun atomicFailureSkipsRuleAndKeepsRemaining() =
        runTest {
            val f = engineFixture()
            f.addRule(
                modifyRule(
                    "bad",
                    "request",
                    """[{"op":"setHeader","name":"X-Bad","value":"1"},{"op":"patchJson","patch":[{"op":"remove","path":"/a"}]}]""",
                    remaining = 1,
                ),
            )
            f.addRule(modifyRule("good", "request", setHeaderOp("X-Good", "1")))
            assertIs<RequestStep.NeedBody>(f.core.beginCall("c1", request(body = BodyPresence.READABLE)))
            val proceed = assertIs<RequestDecision.Proceed>(f.core.provideRequestBody("c1", captured("not json")))
            assertNull(proceed.head.headers.value("X-Bad"))
            assertEquals("1", proceed.head.headers.value("X-Good"))
            assertSame(BodyChoice.Unchanged, proceed.body)
            assertEquals("bodyNotJson", f.lastErrorReason("bad"))
            assertEquals(1L, f.remaining("bad"))
            assertEquals(JsonPrimitive(true), f.rule("bad")["enabled"])
            assertEquals(0, f.hitCount("bad"))
            assertEquals(1, f.hitCount("good"))
        }

    @Test fun unknownActionTypeIsSkippedAndRecorded() =
        runTest {
            val stored =
                """
                {"formatVersion":1,"rules":[
                  {"rule":{"id":"future","enabled":true,"match":{"url":{"type":"glob","value":"*"}},
                           "action":{"type":"delay","milliseconds":100},"remaining":1},"hitCount":0},
                  {"rule":{"id":"good","enabled":true,"match":{"url":{"type":"glob","value":"*"}},
                           "action":{"type":"modify","target":"request","operations":[{"op":"setHeader","name":"X-Good","value":"1"}]}},"hitCount":0}
                ]}
                """.trimIndent()
            val f = engineFixture(storage = MemoryRuleStorage(stored.encodeToByteArray()))
            val proceed = assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request()))
            assertEquals("1", proceed.head.headers.value("X-Good"))
            assertEquals("unsupportedAction", f.lastErrorReason("future"))
            assertEquals(1L, f.remaining("future"))
            assertEquals(0, f.hitCount("future"))
        }

    /** A stored rule whose `match` this version cannot read (unknown type, wrong JSON shape) does not match. */
    @Test fun malformedStoredMatchDoesNotMatch() =
        runTest {
            val modify = """"action":{"type":"modify","target":"request","operations":[{"op":"setHeader","name":"X-Bad","value":"1"}]}"""
            val stored =
                """
                {"formatVersion":1,"rules":[
                  {"rule":{"id":"unknownType","enabled":true,"match":{"url":{"type":"regex","value":".*"}},$modify},"hitCount":0},
                  {"rule":{"id":"urlNotObject","enabled":true,"match":{"url":"*"},$modify},"hitCount":0},
                  {"rule":{"id":"methodNotPrimitive","enabled":true,"match":{"method":{"x":1},"url":{"type":"glob","value":"*"}},$modify},
                   "hitCount":0},
                  {"rule":{"id":"good","enabled":true,"match":{"url":{"type":"glob","value":"*"}},
                           "action":{"type":"modify","target":"request","operations":[{"op":"setHeader","name":"X-Good","value":"1"}]}},"hitCount":0}
                ]}
                """.trimIndent()
            val f = engineFixture(storage = MemoryRuleStorage(stored.encodeToByteArray()))
            val proceed = assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request()))
            assertEquals("1", proceed.head.headers.value("X-Good"))
            assertNull(proceed.head.headers.value("X-Bad"))
            for (id in listOf("unknownType", "urlNotObject", "methodNotPrimitive")) {
                assertEquals(0, f.hitCount(id), id)
                assertNull(f.lastErrorReason(id), id)
            }
        }
}
