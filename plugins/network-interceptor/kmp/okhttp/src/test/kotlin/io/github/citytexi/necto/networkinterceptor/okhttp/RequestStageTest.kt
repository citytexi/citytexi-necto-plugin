package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.CallOutcome
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class RequestStageTest {
    private lateinit var f: Fixture

    @BeforeTest fun setUp() {
        f = Fixture()
    }

    @AfterTest fun tearDown() = f.close()

    private fun execute(request: Request): Pair<Int, String> =
        f
            .client()
            .newCall(request)
            .execute()
            .use { it.code to it.body!!.string() }

    private fun post(body: okhttp3.RequestBody) =
        Request
            .Builder()
            .url(f.base)
            .post(body)
            .build()

    @Test fun mockSkipsServer() {
        f.addRule(
            mockRule(
                "m",
                f.base,
                """{"status":201,"headers":[{"name":"X-Mock","value":"1"}],"body":{"encoding":"utf8","data":"hi"}}""",
            ),
        )
        val response = f.client().newCall(Request.Builder().url(f.base).build()).execute()
        response.use {
            assertEquals(201, it.code)
            assertEquals("1", it.header("X-Mock"))
            assertEquals("2", it.header("Content-Length"))
            assertEquals("hi", it.body!!.string())
        }
        assertEquals(0, f.server.requestCount)
        assertEquals(1, f.hitCount("m"))
        assertEquals(listOf(CallOutcome.COMPLETED), f.calls.outcomes())
    }

    @Test fun requestSetHeaderAndRemoveHeader() {
        f.addRule(
            modifyRule(
                "r",
                f.base,
                "request",
                """[{"op":"setHeader","name":"X-New","value":"1"},{"op":"removeHeader","name":"X-Old"}]""",
            ),
        )
        f.server.enqueue(MockResponse().setBody("ok"))
        execute(
            Request
                .Builder()
                .url(f.base)
                .header("X-Old", "x")
                .build(),
        )
        val sent = f.takeRequest()
        assertEquals("1", sent.getHeader("X-New"))
        assertNull(sent.getHeader("X-Old"))
    }

    @Test fun requestReplaceBody() {
        f.addRule(modifyRule("r", f.base, "request", """[{"op":"replaceBody","body":{"encoding":"utf8","data":"new body"}}]"""))
        f.server.enqueue(MockResponse().setBody("ok"))
        execute(post("old".toRequestBody("text/plain".toMediaType())))
        val sent = f.takeRequest()
        assertEquals("new body", sent.body.readUtf8())
        assertEquals("8", sent.getHeader("Content-Length"))
    }

    @Test fun requestPatchJson() {
        f.addRule(modifyRule("r", f.base, "request", PATCH_A))
        f.server.enqueue(MockResponse().setBody("ok"))
        execute(post("""{"a":1}""".toRequestBody("application/json".toMediaType())))
        assertEquals("""{"a":2}""", f.takeRequest().body.readUtf8())
        assertEquals(1, f.hitCount("r"))
    }

    @Test fun largeRequestUnchangedSendsAllBytes() {
        f.addRule(modifyRule("r", f.base, "request", PATCH_A))
        f.server.enqueue(MockResponse().setBody("ok"))
        execute(post(CountingBody(600_000)))
        assertEquals(600_000, f.takeRequest().bodySize)
        assertEquals("bodyTooLarge", f.lastErrorReason("r"))
    }

    @Test fun oneShotBodyUntouchedWithoutRules() {
        val body = CountingBody(10, oneShot = true)
        f.server.enqueue(MockResponse().setBody("ok"))
        execute(post(body))
        assertEquals(10, f.takeRequest().bodySize)
        assertEquals(1, body.writes)
    }

    @Test fun oneShotWithPatchJsonFailsStreaming() {
        f.addRule(modifyRule("r", f.base, "request", PATCH_A))
        val body = CountingBody(10, oneShot = true)
        f.server.enqueue(MockResponse().setBody("ok"))
        execute(post(body))
        assertEquals(10, f.takeRequest().bodySize)
        assertEquals(1, body.writes)
        assertEquals("streamingBody", f.lastErrorReason("r"))
    }

    @Test fun unparsableContentTypeSentAsGiven() {
        f.addRule(modifyRule("r", f.base, "request", """[{"op":"setHeader","name":"Content-Type","value":"json"}]"""))
        f.server.enqueue(MockResponse().setBody("ok"))
        execute(post("{}".toRequestBody("application/json".toMediaType())))
        assertEquals("json", f.takeRequest().getHeader("Content-Type"))
        assertEquals(1, f.logger.warnings().count { it.contains("Content-Type") })
    }

    @Test fun contentTypeHeaderDifferentFromBodyTypeReportsSentValue() {
        f.addRule(modifyRule("r", f.base, "request", """[{"op":"setHeader","name":"X-R","value":"1"}]"""))
        assertReportedContentTypeIsSent()
    }

    @Test fun contentTypeHeaderDifferentFromBodyTypeReportsSentValueWhenRequestUnedited() {
        // A response-stage rule hits the call (so it is reported) without editing the request.
        f.addRule(modifyRule("r", f.base, "response", """[{"op":"setHeader","name":"X-R","value":"1"}]"""))
        assertReportedContentTypeIsSent()
    }

    private fun assertReportedContentTypeIsSent() {
        f.server.enqueue(MockResponse().setBody("ok"))
        execute(
            Request
                .Builder()
                .url(f.base)
                .header("Content-Type", "application/json")
                .post("x".toRequestBody("text/plain".toMediaType()))
                .build(),
        )
        val sent = f.takeRequest().getHeader("Content-Type")
        assertEquals("text/plain; charset=utf-8", sent)
        val reported = f.reporter.calls.flatMap { call -> call.requestHeaders.filter { it.name.equals("Content-Type", true) } }
        assertEquals(listOf(sent), reported.map { it.value }.distinct())
    }

    @Test fun endCallOncePerPath() {
        f.server.enqueue(MockResponse().setBody("ok"))
        execute(Request.Builder().url(f.base).build())
        f.addRule(mockRule("m", f.base, """{"status":200}"""))
        execute(Request.Builder().url(f.base).build())
        assertEquals(listOf(CallOutcome.COMPLETED, CallOutcome.COMPLETED), f.calls.outcomes())
    }

    @Test fun connectionFailureEndsFailedOnce() {
        val url = f.base
        f.server.shutdown()
        assertFailsWith<IOException> { f.client().newCall(Request.Builder().url(url).build()).execute() }
        assertEquals(listOf(CallOutcome.FAILED), f.calls.outcomes())
    }
}
