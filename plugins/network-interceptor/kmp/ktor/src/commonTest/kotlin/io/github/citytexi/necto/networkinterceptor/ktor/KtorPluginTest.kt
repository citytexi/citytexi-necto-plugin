@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.github.citytexi.necto.networkinterceptor.ktor

import io.github.citytexi.necto.networkinterceptor.CallReporter
import io.github.citytexi.necto.networkinterceptor.Clock
import io.github.citytexi.necto.networkinterceptor.ConnectionState
import io.github.citytexi.necto.networkinterceptor.InterceptedCall
import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorConfig
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorCore
import io.github.citytexi.necto.networkinterceptor.RuleStorage
import io.ktor.client.HttpClient
import io.ktor.client.engine.mergeHeaders
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.prepareGet
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.contentType
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.availableForRead
import io.ktor.utils.io.charsets.MalformedInputException
import io.ktor.utils.io.readRemaining
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeConnection(
    initial: Boolean,
) : ConnectionState {
    val state = MutableStateFlow(initial)
    override val isConnected: StateFlow<Boolean> get() = state
}

private class MemoryRuleStorage : RuleStorage {
    var bytes: ByteArray? = null

    override suspend fun read(): ByteArray? = bytes

    override suspend fun write(bytes: ByteArray) {
        this.bytes = bytes
    }
}

private class RecordingReporter : CallReporter {
    val calls = mutableListOf<InterceptedCall>()

    override fun report(call: InterceptedCall) {
        calls += call
    }
}

private const val URL = "https://api.example.com/users/1"

private class RecordingLogger : InterceptorLogger {
    val lines = mutableListOf<Pair<InterceptorLogger.Level, String>>()

    override fun log(
        level: InterceptorLogger.Level,
        message: String,
    ) {
        lines += level to message
    }
}

private class Fixture(
    val core: NetworkInterceptorCore,
    val reporter: RecordingReporter,
    val logger: RecordingLogger,
)

private fun TestScope.fixture(connected: Boolean = true): Fixture {
    val reporter = RecordingReporter()
    val logger = RecordingLogger()
    val clock =
        object : Clock {
            override fun nowEpochMilliseconds(): Long = testScheduler.currentTime
        }
    val core =
        NetworkInterceptorCore(
            storage = MemoryRuleStorage(),
            connection = FakeConnection(connected),
            config =
                NetworkInterceptorConfig {
                    startupWaitMilliseconds = 0
                    this.reporter = reporter
                    this.logger = logger
                    this.clock = clock
                    scope = backgroundScope
                },
        )
    return Fixture(core, reporter, logger)
}

private fun TestScope.mockEngine(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData): MockEngine =
    MockEngine(
        MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler(handler)
        },
    )

private fun client(
    engine: MockEngine,
    core: NetworkInterceptorCore?,
    expectSuccess: Boolean = false,
): HttpClient =
    HttpClient(engine) {
        this.expectSuccess = expectSuccess
        install(NetworkInterceptorKtor) { this.core = core }
    }

private fun json(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject

private suspend fun Fixture.addRule(rule: String) {
    core.handlers.rulesSet(json("""{"rule":$rule}"""))
}

private suspend fun Fixture.lastErrorReason(id: String): String? {
    val rule =
        core.handlers
            .rulesList(JsonObject(emptyMap()))
            .jsonObject["rules"]!!
            .jsonArray
            .map { it.jsonObject }
            .single { (it["id"] as JsonPrimitive).content == id }
    return (rule["lastError"] as? JsonObject)?.let { (it["reason"] as JsonPrimitive).content }
}

private suspend fun Fixture.hitCount(id: String): Long {
    val rule =
        core.handlers
            .rulesList(JsonObject(emptyMap()))
            .jsonObject["rules"]!!
            .jsonArray
            .map { it.jsonObject }
            .single { (it["id"] as JsonPrimitive).content == id }
    return (rule["hitCount"] as JsonPrimitive).content.toLong()
}

private fun TestScope.observe(f: Fixture): MutableList<JsonObject> {
    val events = mutableListOf<JsonObject>()
    backgroundScope.launch {
        f.core.handlers
            .interceptsObserve(JsonObject(emptyMap()))
            .collect { events += it.jsonObject }
    }
    runCurrent()
    return events
}

private fun pausedId(event: JsonObject): String = (event["intercept"]!!.jsonObject["id"] as JsonPrimitive).content

private fun modifyRule(
    id: String,
    target: String,
    operations: String,
): String =
    """
    {"id":"$id","enabled":true,"match":{"url":{"type":"glob","value":"https://api.example.com/*"}},
     "action":{"type":"modify","target":"$target","operations":$operations}}
    """.trimIndent()

private fun breakpointRule(
    id: String,
    target: String,
): String =
    """
    {"id":"$id","enabled":true,"match":{"url":{"type":"glob","value":"https://api.example.com/*"}},
     "action":{"type":"breakpoint","target":"$target"}}
    """.trimIndent()

private const val PATCH_A = """[{"op":"patchJson","patch":[{"op":"replace","path":"/a","value":2}]}]"""

/** A request body that records whether anything asked it for its bytes. */
private class TrackedWriteContent(
    private val bytes: ByteArray,
) : OutgoingContent.WriteChannelContent() {
    var written = false
    override val contentType: ContentType = ContentType.Application.Json

    override suspend fun writeTo(channel: ByteWriteChannel) {
        written = true
        var offset = 0
        while (offset < bytes.size) {
            val end = minOf(bytes.size, offset + 8192)
            channel.writeFully(bytes, offset, end)
            offset = end
        }
    }
}

class KtorPluginTest {
    @Test fun coreNullPassesThrough() =
        runTest {
            val engine = mockEngine { respond("ok", HttpStatusCode.OK) }
            val response = client(engine, null).get(URL)
            assertEquals("ok", response.bodyAsText())
            assertEquals(1, engine.requestHistory.size)
        }

    @Test fun mockRuleReturnsMockWithoutHittingEngine() =
        runTest {
            val f = fixture()
            f.addRule(
                """
                {"id":"m","enabled":true,"match":{"url":{"type":"glob","value":"https://api.example.com/*"}},
                 "action":{"type":"mock","response":{"status":201,"headers":[{"name":"X-Mock","value":"yes"}],
                           "body":{"encoding":"utf8","data":"{\"mock\":true}"}}}}
                """.trimIndent(),
            )
            val engine = mockEngine { error("the engine must not be called for a mocked call") }
            val response = client(engine, f.core).get(URL)
            assertEquals(201, response.status.value)
            assertEquals("yes", response.headers["X-Mock"])
            assertEquals("""{"mock":true}""", response.bodyAsText())
            assertEquals(0, engine.requestHistory.size)
        }

    @Test fun requestModifyReachesEngine() =
        runTest {
            val f = fixture()
            f.addRule(modifyRule("r", "request", """[{"op":"setHeader","name":"X-Added","value":"1"}]"""))
            val engine = mockEngine { respond("ok") }
            client(engine, f.core).post(URL) {
                contentType(ContentType.Text.Plain)
                setBody("hello")
            }
            val sent = engine.requestHistory.single()
            assertEquals("1", sent.headers["X-Added"])
            assertEquals("hello", sent.body.toByteArray().decodeToString())
            assertEquals(ContentType.Text.Plain, sent.body.contentType?.withoutParameters())
        }

    @Test fun unparsableEditedContentTypeIsSentAsGiven() =
        runTest {
            val f = fixture()
            // Passes the core's header check (visible ASCII) but is not a media type Ktor's ContentType can parse.
            f.addRule(modifyRule("r", "request", """[{"op":"setHeader","name":"Content-Type","value":"json"}]"""))
            val engine = mockEngine { respond("ok") }
            client(engine, f.core).post(URL) {
                contentType(ContentType.Text.Plain)
                setBody("hello")
            }
            val sent = engine.requestHistory.single()
            // What an engine puts on the wire: Ktor engines build their headers with mergeHeaders.
            val wire = mutableListOf<Pair<String, String>>()
            @OptIn(io.ktor.utils.io.InternalAPI::class)
            mergeHeaders(sent.headers, sent.body) { name, value -> wire += name to value }
            assertEquals(listOf("json"), wire.filter { it.first.equals(HttpHeaders.ContentType, ignoreCase = true) }.map { it.second })
            assertEquals("hello", sent.body.toByteArray().decodeToString())
            assertEquals(1, f.hitCount("r"))
            assertTrue(
                f.logger.lines.any { (level, line) -> level == InterceptorLogger.Level.WARN && line.contains("\"json\"") },
                "logs: ${f.logger.lines}",
            )
            assertTrue(
                f.logger.lines.contains(
                    InterceptorLogger.Level.WARN to
                        "network-interceptor: Content-Type \"json\" is not a media type Ktor can parse; sending it as given",
                ),
                "logs: ${f.logger.lines}",
            )
        }

    @Test fun bodyThatDoesNotDecodeIsNotReadableAndReachesTheAppUnchanged() =
        runTest {
            val f = fixture()
            f.addRule(modifyRule("res", "response", PATCH_A))
            // Labeled gzip but sent plain: small enough to read whole, yet it does not decode.
            val plain = """{"a":1}""".encodeToByteArray()
            val engine =
                mockEngine {
                    respond(
                        plain,
                        HttpStatusCode.OK,
                        headersOf(
                            HttpHeaders.ContentEncoding to listOf("gzip"),
                            HttpHeaders.ContentType to listOf("application/json"),
                        ),
                    )
                }
            val response = client(engine, f.core).get(URL)
            assertContentEquals(plain, response.bodyAsBytes())
            assertEquals("gzip", response.headers[HttpHeaders.ContentEncoding])
            // Not "bodyTooLarge": the body was small, it just could not be shown (contract section 7).
            assertEquals("bodyNotReadable", f.lastErrorReason("res"))
            assertEquals(0, f.hitCount("res"))
        }

    @Test fun responseModifyReachesApp() =
        runTest {
            val f = fixture()
            f.addRule(
                modifyRule(
                    "r",
                    "response",
                    """[{"op":"setStatus","value":202},{"op":"setHeader","name":"X-R","value":"1"},
                    {"op":"replaceBody","body":{"encoding":"utf8","data":"changed"}}]""",
                ),
            )
            val engine = mockEngine { respond("original", HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, "8")) }
            val response = client(engine, f.core).get(URL)
            assertEquals(202, response.status.value)
            assertEquals("1", response.headers["X-R"])
            assertEquals("7", response.headers[HttpHeaders.ContentLength])
            assertEquals("changed", response.bodyAsText())
        }

    @Test fun requestBreakpointResumeWithEdit() =
        runTest {
            val f = fixture()
            f.addRule(breakpointRule("bp", "request"))
            val events = observe(f)
            val engine = mockEngine { respond("ok") }
            val call =
                async {
                    client(engine, f.core).post(URL) {
                        contentType(ContentType.Text.Plain)
                        setBody("original")
                    }
                }
            runCurrent()
            val paused = events.single()
            assertEquals(JsonPrimitive("paused"), paused["type"])
            val body = paused["intercept"]!!.jsonObject["request"]!!.jsonObject["body"]!!.jsonObject
            assertEquals(JsonPrimitive("original"), body["data"])
            f.core.handlers.interceptsResume(
                json(
                    """{"interceptId":"${pausedId(paused)}","action":"continue","request":{
                    "headers":[{"name":"X-Edited","value":"1"},{"name":"Content-Type","value":"text/plain"}],
                    "body":{"encoding":"utf8","data":"edited"}}}""",
                ),
            )
            assertEquals("ok", call.await().bodyAsText())
            val sent = engine.requestHistory.single()
            assertEquals("1", sent.headers["X-Edited"])
            assertEquals("edited", sent.body.toByteArray().decodeToString())
            assertEquals(ContentType.Text.Plain, sent.body.contentType?.withoutParameters())
        }

    @Test fun engineRejectingTheEditedRequestFailsWithAbortedException() =
        runTest {
            val f = fixture()
            f.addRule(breakpointRule("bp", "request"))
            val events = observe(f)
            // Stands in for a client rule the core cannot check, such as OkHttp's full IDNA host check.
            val rejection = IllegalArgumentException("Invalid URL host")
            val engine =
                mockEngine { request ->
                    if (request.url.encodedPath == "/edited") throw rejection
                    respond("ok")
                }
            val call = async { runCatching { client(engine, f.core).get(URL) } }
            runCurrent()
            f.core.handlers.interceptsResume(
                json(
                    """{"interceptId":"${pausedId(
                        events.single(),
                    )}","action":"continue","request":{"url":"https://api.example.com/edited"}}""",
                ),
            )
            val error = call.await().exceptionOrNull()
            val aborted = assertIs<NetworkInterceptorAbortedException>(error, "got $error")
            assertIs<IOException>(aborted)
            assertTrue(aborted.message!!.startsWith("network-interceptor"), aborted.message)
            assertTrue(aborted.message!!.contains("Invalid URL host"), aborted.message)
            // Coroutines may hand on a copy of the engine's exception (stack trace recovery): compare type and message.
            val cause = assertIs<IllegalArgumentException>(aborted.cause)
            assertEquals(rejection.message, cause.message)
            assertEquals(
                InterceptedCall.State.FAILED,
                f.reporter.calls
                    .last()
                    .state,
            )
        }

    @Test fun engineRejectingAnUneditedRequestKeepsItsException() =
        runTest {
            val f = fixture()
            f.addRule(modifyRule("res", "response", """[{"op":"setHeader","name":"X-Res","value":"1"}]"""))
            val engine = mockEngine { throw IllegalArgumentException("engine says no") }
            val error = runCatching { client(engine, f.core).get(URL) }.exceptionOrNull()
            // The app made this request itself: it gets what the engine threw, as without the plugin.
            assertIs<IllegalArgumentException>(error, "got $error")
            assertEquals("engine says no", error.message)
        }

    @Test fun abortThrowsAbortedException() =
        runTest {
            val f = fixture()
            f.addRule(breakpointRule("bp", "request"))
            val events = observe(f)
            val engine = mockEngine { respond("ok") }
            val call = async { runCatching { client(engine, f.core).get(URL) } }
            runCurrent()
            f.core.handlers.interceptsResume(json("""{"interceptId":"${pausedId(events.single())}","action":"abort"}"""))
            val error = call.await().exceptionOrNull()
            val aborted = assertIs<NetworkInterceptorAbortedException>(error)
            assertIs<IOException>(aborted)
            assertTrue(aborted.message!!.contains("network-interceptor"), aborted.message)
            assertEquals(0, engine.requestHistory.size)
            assertEquals(
                InterceptedCall.State.FAILED,
                f.reporter.calls
                    .last()
                    .state,
            )
        }

    @Test fun noRuleCallDoesNotReadBody() =
        runTest {
            // Connected without rules, and disconnected with body rules: neither may touch either body.
            for (connected in listOf(true, false)) {
                val f = fixture(connected)
                if (!connected) {
                    f.addRule(modifyRule("req", "request", PATCH_A))
                    f.addRule(modifyRule("res", "response", PATCH_A))
                }
                val requestBody = TrackedWriteContent("""{"a":1}""".encodeToByteArray())
                val responseBytes = """{"a":1}""".encodeToByteArray()
                val responseChannel = ByteReadChannel(responseBytes)
                val engine = mockEngine { respond(responseChannel, HttpStatusCode.OK) }
                val client = client(engine, f.core)
                client.prepareGet(URL) { setBody(requestBody) }.execute {
                    assertEquals(responseBytes.size, responseChannel.availableForRead, "connected=$connected: response body read")
                }
                assertFalse(requestBody.written, "connected=$connected: request body read")
                assertEquals(1, engine.requestHistory.size)
            }
        }

    @Test fun oversizedBodyIsForwardedWhole() =
        runTest {
            val f = fixture()
            f.addRule(modifyRule("req", "request", PATCH_A))
            f.addRule(modifyRule("res", "response", PATCH_A))
            val requestBytes = ByteArray(600_000) { (it * 31 % 251).toByte() }
            val responseBytes = ByteArray(600_000) { (it * 17 % 241).toByte() }
            var received: ByteArray? = null
            val engine =
                mockEngine { data ->
                    received = data.body.toByteArray()
                    respond(ByteReadChannel(responseBytes), HttpStatusCode.OK)
                }
            val response = client(engine, f.core).post(URL) { setBody(TrackedWriteContent(requestBytes)) }
            assertContentEquals(responseBytes, response.bodyAsBytes())
            assertContentEquals(requestBytes, received)
            assertEquals("bodyTooLarge", f.lastErrorReason("req"))
            assertEquals("bodyTooLarge", f.lastErrorReason("res"))
        }

    @Test fun cancelCallsEndCallCancelled() =
        runTest {
            val f = fixture()
            f.addRule(breakpointRule("bp", "request"))
            val events = observe(f)
            val engine = mockEngine { respond("ok") }
            val job = launch { client(engine, f.core).get(URL) }
            runCurrent()
            val id = pausedId(events.single())
            job.cancel()
            runCurrent()
            assertEquals(json("""{"type":"ended","interceptId":"$id","reason":"cancelled"}"""), events[1])
            val end = f.reporter.calls.last()
            assertEquals(InterceptedCall.State.FAILED, end.state)
            assertEquals("cancelled", end.errorSummary)
            assertEquals(0, engine.requestHistory.size)
        }

    @Test fun streamingResponseIsNotBuffered() =
        runTest {
            val f = fixture()
            f.addRule(breakpointRule("bp", "response"))
            val events = observe(f)
            val stream = "data: 1\n\ndata: 2\n\n".encodeToByteArray()
            val responseChannel = ByteReadChannel(stream)
            val engine =
                mockEngine {
                    respond(responseChannel, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "text/event-stream"))
                }
            val result =
                async {
                    client(engine, f.core).prepareGet(URL).execute { response ->
                        response
                            .bodyAsChannel()
                            .readRemaining()
                            .readByteArray()
                            .decodeToString()
                    }
                }
            runCurrent()
            val paused = events.single()
            val response = paused["intercept"]!!.jsonObject["response"]!!.jsonObject
            assertEquals(JsonPrimitive("streamingBody"), response["bodyUnavailable"])
            assertNull(response["body"])
            assertEquals(stream.size, responseChannel.availableForRead)
            f.core.handlers.interceptsResume(json("""{"interceptId":"${pausedId(paused)}","action":"continue"}"""))
            assertEquals(stream.decodeToString(), result.await())
        }

    @Test fun redirectMatchesOnceAndAppliesResponseRulesToFinal() =
        runTest {
            val f = fixture()
            f.addRule(modifyRule("req", "request", """[{"op":"setHeader","name":"X-Req","value":"1"}]"""))
            f.addRule(modifyRule("res", "response", """[{"op":"setHeader","name":"X-Res","value":"1"}]"""))
            val engine =
                mockEngine { data ->
                    if (data.url.encodedPath == "/users/1") {
                        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://api.example.com/users/2"))
                    } else {
                        respond("final", HttpStatusCode.OK)
                    }
                }
            val response = client(engine, f.core).get(URL)
            assertEquals(200, response.status.value)
            assertEquals("1", response.headers["X-Res"])
            assertEquals("final", response.bodyAsText())
            assertEquals(2, engine.requestHistory.size)
            assertTrue(engine.requestHistory.all { it.headers["X-Req"] == "1" })
            assertEquals(1, f.hitCount("req"))
            assertEquals(1, f.hitCount("res"))
            // One call: one started and one end record, both for the same callId.
            assertEquals(2, f.reporter.calls.size)
            assertEquals(
                1,
                f.reporter.calls
                    .map { it.id }
                    .distinct()
                    .size,
            )
            assertEquals(
                200,
                f.reporter.calls
                    .last()
                    .status,
            )
        }

    @Test fun retryIsOneCallRegardlessOfInstallOrder() =
        runTest {
            for (retryFirst in listOf(true, false)) {
                val f = fixture()
                f.addRule(modifyRule("req", "request", """[{"op":"setHeader","name":"X-Req","value":"1"}]"""))
                var attempts = 0
                val engine =
                    mockEngine {
                        attempts++
                        if (attempts == 1) respond("busy", HttpStatusCode.InternalServerError) else respond("ok", HttpStatusCode.OK)
                    }
                val client =
                    HttpClient(engine) {
                        if (retryFirst) {
                            install(HttpRequestRetry) {
                                retryOnServerErrors(maxRetries = 2)
                                constantDelay(1)
                            }
                        }
                        install(NetworkInterceptorKtor) { core = f.core }
                        if (!retryFirst) {
                            install(HttpRequestRetry) {
                                retryOnServerErrors(maxRetries = 2)
                                constantDelay(1)
                            }
                        }
                    }
                val response = client.get(URL)
                assertEquals(200, response.status.value, "retryFirst=$retryFirst")
                assertEquals(2, engine.requestHistory.size, "retryFirst=$retryFirst")
                assertEquals(1, f.hitCount("req"), "retryFirst=$retryFirst")
                assertEquals(2, f.reporter.calls.size, "retryFirst=$retryFirst")
                assertEquals(
                    1,
                    f.reporter.calls
                        .map { it.id }
                        .distinct()
                        .size,
                    "retryFirst=$retryFirst",
                )
            }
        }

    @Test fun mockWithRedirectNeverHitsEngine() =
        runTest {
            val f = fixture()
            f.addRule(
                """
                {"id":"m","enabled":true,"match":{"url":{"type":"glob","value":"https://api.example.com/*"}},
                 "action":{"type":"mock","response":{"status":302,
                           "headers":[{"name":"Location","value":"https://api.example.com/elsewhere"}]}}}
                """.trimIndent(),
            )
            val engine = mockEngine { respond("server", HttpStatusCode.OK) }
            val response = client(engine, f.core).get(URL)
            assertEquals(302, response.status.value)
            assertEquals(0, engine.requestHistory.size)
            assertEquals(1, f.hitCount("m"))
        }

    @Test fun expectSuccessErrorStillGetsResponseRules() =
        runTest {
            val f = fixture()
            f.addRule(
                modifyRule(
                    "res",
                    "response",
                    """[{"op":"setHeader","name":"X-R","value":"1"},{"op":"replaceBody","body":{"encoding":"utf8","data":"modified"}}]""",
                ),
            )
            f.addRule(breakpointRule("bp", "response"))
            val events = observe(f)
            val engine = mockEngine { respond("boom", HttpStatusCode.InternalServerError) }
            val call = async { runCatching { client(engine, f.core, expectSuccess = true).get(URL) } }
            runCurrent()
            val paused = events.single()
            assertEquals(JsonPrimitive(500), paused["intercept"]!!.jsonObject["response"]!!.jsonObject["status"])
            f.core.handlers.interceptsResume(json("""{"interceptId":"${pausedId(paused)}","action":"continue"}"""))
            val error = assertIs<ServerResponseException>(call.await().exceptionOrNull())
            assertEquals(500, error.response.status.value)
            assertEquals("1", error.response.headers["X-R"])
            assertEquals("modified", error.response.bodyAsText())
            assertTrue(error.message.contains("modified"), error.message)
            assertEquals(1, f.hitCount("res"))
            assertEquals(1, f.hitCount("bp"))
            assertEquals(
                InterceptedCall.State.COMPLETED,
                f.reporter.calls
                    .last()
                    .state,
            )
        }

    @Test fun mockErrorStatusThrowsWithExpectSuccess() =
        runTest {
            val f = fixture()
            f.addRule(
                """
                {"id":"m","enabled":true,"match":{"url":{"type":"glob","value":"https://api.example.com/*"}},
                 "action":{"type":"mock","response":{"status":404,"body":{"encoding":"utf8","data":"missing"}}}}
                """.trimIndent(),
            )
            val engine = mockEngine { respond("server", HttpStatusCode.OK) }
            val error = assertFailsWith<ClientRequestException> { client(engine, f.core, expectSuccess = true).get(URL) }
            assertEquals(404, error.response.status.value)
            assertTrue(error.message.contains("missing"), error.message)
            assertEquals(0, engine.requestHistory.size)
        }

    @Test fun errorBodyThatFailsDecodingIsNamedInTheMessage() =
        runTest {
            val f = fixture()
            // Not valid UTF-8. Ktor's decoder fails on it with MalformedInputException on iOS and replaces the bad
            // bytes on the JVM; the message then names the failure or carries the text, as Ktor's own validation does.
            val bytes = byteArrayOf(0xC3.toByte(), 0x28, 0xFF.toByte())
            val engine =
                mockEngine {
                    respond(bytes, HttpStatusCode.NotFound, headersOf(HttpHeaders.ContentType, "text/plain; charset=UTF-8"))
                }
            val decoded = runCatching { client(engine, null).get(URL).bodyAsText() }
            val expected =
                decoded.fold(
                    onSuccess = { it },
                    onFailure = {
                        assertIs<MalformedInputException>(it)
                        "<body failed decoding>"
                    },
                )
            val error = assertFailsWith<ClientRequestException> { client(engine, f.core, expectSuccess = true).get(URL) }
            assertEquals(404, error.response.status.value)
            assertTrue(error.message.endsWith("Text: \"$expected\""), error.message)
        }

    @Test fun modifiedToSuccessDoesNotThrow() =
        runTest {
            val f = fixture()
            f.addRule(modifyRule("res", "response", """[{"op":"setStatus","value":200}]"""))
            val engine = mockEngine { respond("boom", HttpStatusCode.InternalServerError) }
            val response = client(engine, f.core, expectSuccess = true).get(URL)
            assertEquals(200, response.status.value)
            assertEquals("boom", response.bodyAsText())
            assertEquals(1, f.hitCount("res"))
        }

    @Test fun expectSuccessFalseNeverThrows() =
        runTest {
            val f = fixture()
            f.addRule(modifyRule("res", "response", """[{"op":"setStatus","value":404}]"""))
            val engine = mockEngine { respond("boom", HttpStatusCode.InternalServerError) }
            val response = client(engine, f.core, expectSuccess = false).get(URL)
            assertEquals(404, response.status.value)
            assertEquals("boom", response.bodyAsText())
            assertEquals(1, f.hitCount("res"))
        }
}
