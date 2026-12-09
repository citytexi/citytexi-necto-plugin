package io.github.citytexi.necto.networkinterceptor.ktor

import io.github.citytexi.necto.networkinterceptor.BODY_CAPTURE_LIMIT
import io.github.citytexi.necto.networkinterceptor.PASS_THROUGH_HEADER
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.engine.okhttp.OkHttpConfig
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.compression.ContentEncoding
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val PATCH_A = """[{"op":"patchJson","patch":[{"op":"replace","path":"/a","value":2}]}]"""

class OkHttpEngineTest {
    private lateinit var server: MockWebServer
    private lateinit var t: TestCore
    private val base get() = server.url("/").toString()

    @BeforeTest fun setUp() {
        server = MockWebServer().apply { start() }
        t = TestCore()
    }

    @AfterTest fun tearDown() {
        t.close()
        server.shutdown()
    }

    private fun client(
        engine: OkHttpConfig.() -> Unit = {},
        block: HttpClientConfig<OkHttpConfig>.() -> Unit = { install(NetworkInterceptorKtor) { core = t.core } },
    ): HttpClient =
        HttpClient(OkHttp) {
            engine(engine)
            block()
        }

    private fun gzip(bytes: ByteArray): ByteArray =
        ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

    /** Takes the next request the server got; fails if there is none. */
    private fun takeRequest() = assertNotNull(server.takeRequest(5, TimeUnit.SECONDS), "server got no request")

    @Test fun redirectAppliesResponseRulesToFinalOnly() =
        runBlocking {
            t.addRule(modifyRule("req", base, "request", """[{"op":"setHeader","name":"X-Req","value":"1"}]"""))
            t.addRule(modifyRule("res", base, "response", """[{"op":"setHeader","name":"X-Res","value":"1"}]"""))
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/final"))
            server.enqueue(MockResponse().setBody("final"))
            client().use { client ->
                val response = client.get("${base}start")
                assertEquals(200, response.status.value)
                assertEquals("final", response.bodyAsText())
                assertEquals("1", response.headers["X-Res"])
            }
            val first = takeRequest()
            val second = takeRequest()
            assertEquals("/start", first.path)
            assertEquals("/final", second.path)
            assertEquals("1", first.getHeader("X-Req"))
            assertEquals("1", second.getHeader("X-Req"))
            assertEquals(1, t.hitCount("req"))
            assertEquals(1, t.hitCount("res"))
        }

    @Test fun retryIsOneCall() =
        runBlocking {
            t.addRule(modifyRule("req", base, "request", """[{"op":"setHeader","name":"X-Req","value":"1"}]"""))
            for (retryFirst in listOf(true, false)) {
                server.enqueue(MockResponse().setResponseCode(503))
                server.enqueue(MockResponse().setBody("ok"))
                val client =
                    client {
                        if (retryFirst) {
                            install(HttpRequestRetry) {
                                retryOnServerErrors(maxRetries = 2)
                                constantDelay(1)
                            }
                        }
                        install(NetworkInterceptorKtor) { core = t.core }
                        if (!retryFirst) {
                            install(HttpRequestRetry) {
                                retryOnServerErrors(maxRetries = 2)
                                constantDelay(1)
                            }
                        }
                    }
                client.use {
                    val response = it.get("${base}retry")
                    assertEquals(200, response.status.value, "retryFirst=$retryFirst")
                    assertEquals("ok", response.bodyAsText())
                }
                assertEquals("1", takeRequest().getHeader("X-Req"), "retryFirst=$retryFirst")
                assertEquals("1", takeRequest().getHeader("X-Req"), "retryFirst=$retryFirst")
            }
            assertEquals(2, t.hitCount("req")) // One per client call, both install orders.
        }

    @Test fun gzipResponseIsDecodedForPatch() =
        runBlocking {
            t.addRule(modifyRule("res", base, "response", PATCH_A))
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setHeader("Content-Encoding", "gzip")
                    .setBody(Buffer().write(gzip("""{"a":1}""".encodeToByteArray()))),
            )
            client().use { client ->
                // The app asks for gzip itself, so OkHttp does not decode it transparently.
                val response = client.get("${base}gz") { header(HttpHeaders.AcceptEncoding, "gzip") }
                val body = response.bodyAsBytes()
                assertEquals(Json.parseToJsonElement("""{"a":2}"""), Json.parseToJsonElement(body.decodeToString()))
                assertNull(response.headers[HttpHeaders.ContentEncoding])
                assertEquals(body.size.toString(), response.headers[HttpHeaders.ContentLength])
            }
            assertEquals(1, t.hitCount("res"))
            assertNull(t.lastError("res"))
        }

    @Test fun gzipBombIsCappedAndForwardedWhole() =
        runBlocking {
            t.addRule(modifyRule("res", base, "response", PATCH_A))
            val plain = ("""{"a":1,"pad":"""" + "0".repeat(BODY_CAPTURE_LIMIT * 8) + "\"}").encodeToByteArray()
            val compressed = gzip(plain)
            assertTrue(compressed.size < BODY_CAPTURE_LIMIT)
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setHeader("Content-Encoding", "gzip")
                    .setBody(Buffer().write(compressed)),
            )
            client().use { client ->
                val response = client.get("${base}bomb") { header(HttpHeaders.AcceptEncoding, "gzip") }
                // The patch failed, so the original compressed bytes reach the app whole.
                val body = response.bodyAsBytes()
                assertContentEquals(compressed, body)
                assertEquals("gzip", response.headers[HttpHeaders.ContentEncoding])
                assertContentEquals(plain, GZIPInputStream(body.inputStream()).use { it.readBytes() })
            }
            // A failed operation applies nothing and is not a hit (contract section 4, atomic operations).
            assertEquals(0, t.hitCount("res"))
            assertEquals("bodyTooLarge", t.lastErrorReason("res"))
        }

    @Test fun gzipLabelOnPlainBodyIsNotReadableAndForwardedUnchanged() =
        runBlocking {
            t.addRule(modifyRule("res", base, "response", PATCH_A))
            val plain = """{"a":1}""".encodeToByteArray()
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setHeader("Content-Encoding", "gzip")
                    .setBody(Buffer().write(plain)),
            )
            client().use { client ->
                val response = client.get("${base}mislabeled") { header(HttpHeaders.AcceptEncoding, "gzip") }
                assertContentEquals(plain, response.bodyAsBytes())
                assertEquals("gzip", response.headers[HttpHeaders.ContentEncoding])
            }
            assertEquals(0, t.hitCount("res"))
            assertEquals("bodyNotReadable", t.lastErrorReason("res"))
        }

    @Test fun contentEncodingPluginInstalledDoesNotDoubleDecode() =
        runBlocking {
            t.addRule(modifyRule("res", base, "response", PATCH_A))
            server.enqueue(
                MockResponse()
                    .setHeader("Content-Type", "application/json")
                    .setHeader("Content-Encoding", "gzip")
                    .setBody(Buffer().write(gzip("""{"a":1}""".encodeToByteArray()))),
            )
            val client =
                client {
                    install(ContentEncoding) { gzip() }
                    install(NetworkInterceptorKtor) { core = t.core }
                }
            client.use {
                val response = it.get("${base}gz")
                assertEquals(Json.parseToJsonElement("""{"a":2}"""), Json.parseToJsonElement(response.bodyAsText()))
            }
            assertEquals(1, t.hitCount("res"))
            assertNull(t.lastError("res"))
        }

    @Test fun innerAdapterGetsTokenAndServerSeesNoHeader() =
        runBlocking {
            val inner = FakeInner().apply { core = t.core }
            t.addRule(modifyRule("req", base, "request", """[{"op":"setHeader","name":"X-Req","value":"1"}]"""))
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/final"))
            server.enqueue(MockResponse().setBody("ok"))
            client(engine = { config { addInterceptor(inner) } }).use { client ->
                assertEquals("ok", client.get("${base}start").bodyAsText())
            }
            // Both engine requests of the one call (the redirect hop too) carry a token the core accepts.
            assertEquals(listOf(true, true), inner.seen.toList())
            repeat(2) {
                val request = takeRequest()
                assertNull(request.getHeader(PASS_THROUGH_HEADER))
                assertEquals("1", request.getHeader("X-Req"))
            }
        }

    @Test fun innerAdapterOnOtherClientAddsNoHeader() =
        runBlocking {
            val inner = FakeInner().apply { core = t.core }
            val other = OkHttpClient.Builder().addInterceptor(inner).build()
            t.addRule(modifyRule("req", base, "request", """[{"op":"setHeader","name":"X-Req","value":"1"}]"""))
            server.enqueue(MockResponse().setBody("ktor"))
            server.enqueue(MockResponse().setBody("other"))
            client().use { client ->
                assertEquals("ktor", client.get("${base}ktor").bodyAsText())
            }
            other.newCall(Request.Builder().url("${base}other").build()).execute().use { assertEquals("other", it.body!!.string()) }
            val ktorRequest = takeRequest()
            assertNull(ktorRequest.getHeader(PASS_THROUGH_HEADER))
            assertEquals("1", ktorRequest.getHeader("X-Req"))
            assertNull(takeRequest().getHeader(PASS_THROUGH_HEADER))
            assertEquals(emptyList(), inner.seen.toList())
        }

    @Test fun noInnerAdapterAddsNoHeader() =
        runBlocking {
            t.addRule(modifyRule("req", base, "request", """[{"op":"setHeader","name":"X-Req","value":"1"}]"""))
            server.enqueue(MockResponse().setBody("ok"))
            client().use { client -> assertEquals("ok", client.get("${base}plain").bodyAsText()) }
            val request = takeRequest()
            assertNull(request.getHeader(PASS_THROUGH_HEADER))
            assertEquals("1", request.getHeader("X-Req"))
        }

    @Test fun okHttpRejectingTheEditedUrlFailsWithAbortedException() =
        runBlocking {
            t.addRule(
                """{"id":"bp","enabled":true,"match":{"url":{"type":"glob","value":"$base*"}},
               "action":{"type":"breakpoint","target":"request"}}""",
            )
            val paused = Channel<JsonObject>(Channel.UNLIMITED)
            val observer =
                launch {
                    t.core.handlers
                        .interceptsObserve(JsonObject(emptyMap()))
                        .collect { paused.send(it.jsonObject) }
                }
            repeat(3) { yield() } // Lets the observer subscribe before the call reaches the breakpoint.
            client().use { client ->
                val call = async { runCatching { client.get("${base}start") } }
                val event = withTimeout(5_000) { paused.receive() }
                val id = (event["intercept"]!!.jsonObject["id"] as JsonPrimitive).content
                // U+0378 is unassigned: the core's host check lets it through (no Unicode tables in common Kotlin), but
                // OkHttp's IDNA check refuses it with IllegalArgumentException inside the engine.
                val edited = "http://a\u0378b.example/x"
                val result =
                    t.core.handlers.interceptsResume(
                        Json.parseToJsonElement("""{"interceptId":"$id","action":"continue","request":{"url":"$edited"}}"""),
                    )
                assertEquals(JsonPrimitive(true), result.jsonObject["resumed"], "resume: $result")
                val error = withTimeout(5_000) { call.await() }.exceptionOrNull()
                val aborted = assertIs<NetworkInterceptorAbortedException>(error, "got $error")
                assertTrue(aborted.message!!.startsWith("network-interceptor"), aborted.message)
                assertIs<IllegalArgumentException>(aborted.cause)
            }
            observer.cancel()
            assertEquals(0, server.requestCount)
        }

    @Test fun editedContentTypeReachesTheServer() =
        runBlocking {
            // A header-only edit on a bytes body: OkHttp's engine must not fall back to the original body's media type.
            t.addRule(modifyRule("req", base, "request", """[{"op":"setHeader","name":"Content-Type","value":"application/json"}]"""))
            server.enqueue(MockResponse().setBody("ok"))
            client().use { client ->
                client.post("${base}ct") {
                    contentType(ContentType.Text.Plain)
                    setBody("{}")
                }
            }
            assertEquals(listOf("application/json"), takeRequest().headers.values(HttpHeaders.ContentType))
        }

    @Test fun unparsableEditedContentTypeReachesTheServerAsGiven() =
        runBlocking {
            t.addRule(modifyRule("req", base, "request", """[{"op":"setHeader","name":"Content-Type","value":"json"}]"""))
            server.enqueue(MockResponse().setBody("ok"))
            client().use { client ->
                val response =
                    client.post("${base}ct") {
                        contentType(ContentType.Text.Plain)
                        setBody("hello")
                    }
                assertEquals("ok", response.bodyAsText())
            }
            val request = takeRequest()
            assertEquals(listOf("json"), request.headers.values(HttpHeaders.ContentType))
            assertEquals("hello", request.body.readUtf8())
            assertEquals(1, t.hitCount("req"))
        }
}
