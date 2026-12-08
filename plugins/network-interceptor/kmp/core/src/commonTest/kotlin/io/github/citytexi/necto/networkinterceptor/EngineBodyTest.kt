@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.github.citytexi.necto.networkinterceptor

import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame

/** Contract section 7 "바디를 읽을 수 없는 경우" and section 8 `needBody`. */
class EngineBodyTest {
    private val patchA = """[{"op":"patchJson","patch":[{"op":"replace","path":"/a","value":2}]}]"""

    @Test fun patchJsonOnReadableBodyNeedsBody() =
        runTest {
            val f = engineFixture()
            f.addRule(modifyRule("p", "request", patchA))
            assertIs<RequestStep.NeedBody>(f.core.beginCall("c1", request(body = BodyPresence.READABLE)))
            val proceed = assertIs<RequestDecision.Proceed>(f.core.provideRequestBody("c1", captured("""{"a":1}""")))
            val replaced = assertIs<BodyChoice.Replaced>(proceed.body)
            assertEquals("""{"a":2}""", replaced.bytes.decodeToString())
            assertEquals(1, f.hitCount("p"))
        }

    @Test fun noRuleNoNeedBody() =
        runTest {
            val f = engineFixture()
            val proceed = assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request(body = BodyPresence.READABLE)))
            assertSame(BodyChoice.Unchanged, proceed.body)
        }

    @Test fun headerOnlyRuleDoesNotNeedBody() =
        runTest {
            val f = engineFixture()
            f.addRule(modifyRule("h", "request", setHeaderOp("X-A", "1")))
            val proceed = assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request(body = BodyPresence.READABLE)))
            assertSame(BodyChoice.Unchanged, proceed.body)
        }

    @Test fun streamingBodyPatchFailsWithStreamingBody() =
        runTest {
            val f = engineFixture()
            f.addRule(modifyRule("p", "request", patchA, remaining = 1))
            val proceed = assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request(body = BodyPresence.STREAMING)))
            assertSame(BodyChoice.Unchanged, proceed.body)
            assertEquals("streamingBody", f.lastErrorReason("p"))
            assertEquals(1L, f.remaining("p"))
            assertEquals(0, f.hitCount("p"))
        }

    @Test fun notReadableBodyPatchFailsWithBodyNotReadable() =
        runTest {
            val f = engineFixture()
            f.addRule(modifyRule("p", "response", patchA))
            assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request()))
            val deliver = assertIs<ResponseDecision.Deliver>(f.core.receiveResponse("c1", response(body = BodyPresence.NOT_READABLE)))
            assertSame(BodyChoice.Unchanged, deliver.body)
            assertEquals("bodyNotReadable", f.lastErrorReason("p"))
        }

    @Test fun truncatedBodyPatchFailsWithBodyTooLarge() =
        runTest {
            val f = engineFixture()
            f.addRule(modifyRule("p", "request", patchA))
            assertIs<RequestStep.NeedBody>(f.core.beginCall("c1", request(body = BodyPresence.READABLE)))
            val body = captured("""{"a":1""", isTruncated = true, byteCount = 600_000)
            val proceed = assertIs<RequestDecision.Proceed>(f.core.provideRequestBody("c1", body))
            assertSame(BodyChoice.Unchanged, proceed.body)
            assertEquals("bodyTooLarge", f.lastErrorReason("p"))
        }

    @Test fun breakpointWithTruncatedBodyRejectsBodyEdit() =
        runTest {
            val f = engineFixture()
            f.addRule(breakpointRule("bp", "request"))
            val events = observe(f)
            assertIs<RequestStep.NeedBody>(f.core.beginCall("c1", request(body = BodyPresence.READABLE)))
            val call = async { f.core.provideRequestBody("c1", captured("""{"a":1""", isTruncated = true, byteCount = 600_000)) }
            runCurrent()
            val body =
                events
                    .single()["intercept"]!!
                    .jsonObject["request"]!!
                    .jsonObject["body"]!!
                    .jsonObject
            assertEquals(JsonPrimitive(true), body["isTruncated"])
            assertEquals(JsonPrimitive(600_000L), body["byteCount"])
            val id = pausedId(events[0])
            assertFailsWith<InvalidInputException> {
                f.core.handlers.interceptsResume(
                    json("""{"interceptId":"$id","action":"continue","request":{"body":{"encoding":"utf8","data":"{}"}}}"""),
                )
            }
            f.core.handlers.interceptsResume(json("""{"interceptId":"$id","action":"continue","request":{"headers":[]}}"""))
            val proceed = assertIs<RequestDecision.Proceed>(call.await())
            assertSame(BodyChoice.Unchanged, proceed.body)
            assertEquals(emptyList(), proceed.head.headers)
        }

    @Test fun bodyFoundUnreadableAfterNeedBodyFailsPatchWithBodyNotReadable() =
        runTest {
            val f = engineFixture()
            f.addRule(modifyRule("p", "response", patchA, remaining = 1))
            assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request()))
            assertIs<ResponseStep.NeedBody>(f.core.receiveResponse("c1", response(body = BodyPresence.READABLE)))
            // The adapter read the body but cannot show it (for example a Content-Encoding it cannot decode).
            val deliver = assertIs<ResponseDecision.Deliver>(f.core.provideResponseBodyUnavailable("c1", BodyPresence.NOT_READABLE))
            assertSame(BodyChoice.Unchanged, deliver.body)
            assertEquals("bodyNotReadable", f.lastErrorReason("p"))
            assertEquals(1L, f.remaining("p"))
            assertEquals(0, f.hitCount("p"))
        }

    @Test fun breakpointOnBodyFoundUnreadablePausesWithoutBody() =
        runTest {
            val f = engineFixture()
            f.addRule(breakpointRule("bp", "response"))
            val events = observe(f)
            assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request()))
            assertIs<ResponseStep.NeedBody>(f.core.receiveResponse("c1", response(body = BodyPresence.READABLE)))
            val call = async { f.core.provideResponseBodyUnavailable("c1", BodyPresence.NOT_READABLE) }
            runCurrent()
            val res = events.single()["intercept"]!!.jsonObject["response"]!!.jsonObject
            assertEquals(null, res["body"])
            assertEquals(JsonPrimitive("notReadable"), res["bodyUnavailable"])
            f.core.handlers.interceptsResume(json("""{"interceptId":"${pausedId(events[0])}","action":"continue"}"""))
            assertSame(BodyChoice.Unchanged, assertIs<ResponseDecision.Deliver>(call.await()).body)
        }

    @Test fun bodyUnavailableTakesOnlyAnUnavailablePresence() =
        runTest {
            val f = engineFixture()
            f.addRule(modifyRule("p", "response", patchA))
            assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request()))
            assertIs<ResponseStep.NeedBody>(f.core.receiveResponse("c1", response(body = BodyPresence.READABLE)))
            // Contract section 8 fixes `presence: notReadable`: a body the adapter read whole is not a streaming body.
            for (presence in listOf(BodyPresence.READABLE, BodyPresence.NONE, BodyPresence.STREAMING)) {
                assertFailsWith<IllegalStateException> { f.core.provideResponseBodyUnavailable("c1", presence) }
            }
            // The call still waits for its body.
            val deliver = assertIs<ResponseDecision.Deliver>(f.core.provideResponseBody("c1", captured("""{"a":1}""")))
            assertEquals("""{"a":2}""", assertIs<BodyChoice.Replaced>(deliver.body).bytes.decodeToString())
        }

    @Test fun breakpointOnStreamingBodyPausesWithoutBody() =
        runTest {
            val f = engineFixture()
            f.addRule(breakpointRule("bp", "request"))
            val events = observe(f)
            val call = async { f.core.beginCall("c1", request(body = BodyPresence.STREAMING)) }
            runCurrent()
            val req = events.single()["intercept"]!!.jsonObject["request"]!!.jsonObject
            assertEquals(null, req["body"])
            assertEquals(JsonPrimitive("streamingBody"), req["bodyUnavailable"])
            f.core.handlers.interceptsResume(json("""{"interceptId":"${pausedId(events[0])}","action":"continue"}"""))
            assertIs<RequestDecision.Proceed>(call.await())
        }

    @Test fun resumeBodyEditReplacesBody() =
        runTest {
            val f = engineFixture()
            f.addRule(breakpointRule("bp", "response"))
            val events = observe(f)
            assertIs<RequestDecision.Proceed>(f.core.beginCall("c1", request()))
            assertIs<ResponseStep.NeedBody>(f.core.receiveResponse("c1", response(body = BodyPresence.READABLE)))
            val call = async { f.core.provideResponseBody("c1", captured("""{"a":1}""")) }
            runCurrent()
            f.core.handlers.interceptsResume(
                json(
                    """{"interceptId":"${pausedId(
                        events[0],
                    )}","action":"continue","response":{"status":503,"body":{"encoding":"utf8","data":"x"}}}""",
                ),
            )
            val deliver = assertIs<ResponseDecision.Deliver>(call.await())
            assertEquals(503, deliver.head.status)
            assertEquals("x", assertIs<BodyChoice.Replaced>(deliver.body).bytes.decodeToString())
        }

    @Test fun mockBodyIsTheOriginalBodyOfTheResponseStage() =
        runTest {
            val f = engineFixture()
            f.addRule(mockRule("mock", 200, """{"a":1}"""))
            f.addRule(modifyRule("p", "response", patchA))
            val respond = assertIs<RequestDecision.Respond>(f.core.beginCall("c1", request()))
            val head = response(respond.status, respond.headers, BodyPresence.READABLE)
            assertIs<ResponseStep.NeedBody>(f.core.receiveResponse("c1", head))
            val deliver =
                assertIs<ResponseDecision.Deliver>(
                    f.core.provideResponseBody("c1", capturedBytes(respond.bytes!!, respond.bytes!!.size.toLong(), false)),
                )
            assertEquals("""{"a":2}""", assertIs<BodyChoice.Replaced>(deliver.body).bytes.decodeToString())
        }

    @Test fun mockBodyStaysUnchangedForHeaderOnlyResponseRule() =
        runTest {
            val f = engineFixture()
            f.addRule(mockRule("mock", 200, """{"a":1}"""))
            f.addRule(modifyRule("h", "response", setHeaderOp("X-B", "1")))
            val respond = assertIs<RequestDecision.Respond>(f.core.beginCall("c1", request()))
            val deliver =
                assertIs<ResponseDecision.Deliver>(
                    f.core.receiveResponse("c1", response(respond.status, respond.headers, BodyPresence.READABLE)),
                )
            assertSame(BodyChoice.Unchanged, deliver.body)
            assertEquals("1", deliver.head.headers.value("X-B"))
        }
}
