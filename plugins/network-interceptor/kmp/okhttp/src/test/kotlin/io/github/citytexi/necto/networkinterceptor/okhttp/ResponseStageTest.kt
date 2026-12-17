package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.CallOutcome
import okhttp3.MediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import okio.BufferedSink
import okio.ForwardingSource
import okio.Source
import okio.buffer
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val SET_X = """[{"op":"setHeader","name":"X-R","value":"1"}]"""

/** A duplex request body: OkHttp keeps sending it while the response streams. */
private class DuplexBody : RequestBody() {
    override fun contentType(): MediaType? = null

    override fun isDuplex(): Boolean = true

    override fun writeTo(sink: BufferedSink) = Unit
}

/** A source that counts how many times it was read. */
private class CountingSource(
    delegate: Source,
) : ForwardingSource(delegate) {
    @Volatile var reads = 0

    override fun read(
        sink: Buffer,
        byteCount: Long,
    ): Long {
        reads++
        return super.read(sink, byteCount)
    }
}

class ResponseStageTest {
    private lateinit var f: Fixture

    @BeforeTest fun setUp() {
        f = Fixture()
    }

    @AfterTest fun tearDown() = f.close()

    private fun get(
        vararg headers: Pair<String, String>,
        client: okhttp3.OkHttpClient = f.client(),
    ): Response {
        val request = Request.Builder().url(f.base)
        headers.forEach { (name, value) -> request.header(name, value) }
        return client.newCall(request.build()).execute()
    }

    private fun gzipResponse(bytes: ByteArray) = MockResponse().setHeader("Content-Encoding", "gzip").setBody(Buffer().write(gzip(bytes)))

    @Test fun responseSetStatusAndHeader() {
        f.addRule(modifyRule("r", f.base, "response", """[{"op":"setStatus","value":202},{"op":"setHeader","name":"X-R","value":"1"}]"""))
        f.server.enqueue(MockResponse().setBody("original"))
        get().use {
            assertEquals(202, it.code)
            assertEquals("1", it.header("X-R"))
            assertEquals("original", it.body!!.string())
        }
    }

    @Test fun contentTypeEditReachesUnchangedBody() {
        f.addRule(
            modifyRule("r", f.base, "response", """[{"op":"setHeader","name":"Content-Type","value":"text/plain; charset=ISO-8859-1"}]"""),
        )
        // "é" in ISO-8859-1: decoding it as the server's UTF-8 would give a replacement character.
        f.server.enqueue(
            MockResponse().setHeader("Content-Type", "text/plain; charset=utf-8").setBody(Buffer().write(byteArrayOf(0xE9.toByte()))),
        )
        get().use {
            assertEquals("text/plain; charset=ISO-8859-1", it.header("Content-Type"))
            assertEquals("text/plain; charset=ISO-8859-1", it.body!!.contentType().toString())
            assertEquals("\u00e9", it.body!!.string())
        }
    }

    @Test fun refusedResponseHeadAborts() {
        f.addRule(modifyRule("r", f.base, "response", SET_X))
        // OkHttp reads a header line starting with ':' as an empty name, which it does not let a builder add.
        f.server.enqueue(largeResponse().addHeaderLenient("", "v"))
        val client = f.client()
        val error = assertFailsWith<NetworkInterceptorAbortedException> { get(client = client) }
        assertTrue(error.message!!.contains("network-interceptor"), error.message)
        assertEquals(listOf(CallOutcome.FAILED), f.calls.outcomes())
        assertConnectionReleased(client)
    }

    @Test fun responseReplaceBody() {
        f.addRule(modifyRule("r", f.base, "response", """[{"op":"replaceBody","body":{"encoding":"utf8","data":"changed"}}]"""))
        f.server.enqueue(MockResponse().setBody("original"))
        get().use {
            assertEquals("7", it.header("Content-Length"))
            assertEquals("changed", it.body!!.string())
        }
    }

    @Test fun responsePatchJson() {
        f.addRule(modifyRule("r", f.base, "response", PATCH_A))
        f.server.enqueue(MockResponse().setBody("""{"a":1}"""))
        get().use { assertEquals("""{"a":2}""", it.body!!.string()) }
    }

    @Test fun modifyAppliesToMock() {
        f.addRule(mockRule("m", f.base, """{"status":200,"body":{"encoding":"utf8","data":"mocked"}}"""))
        f.addRule(modifyRule("r", f.base, "response", SET_X))
        get().use {
            assertEquals("1", it.header("X-R"))
            assertEquals("mocked", it.body!!.string())
        }
        assertEquals(1, f.hitCount("m"))
        assertEquals(1, f.hitCount("r"))
    }

    @Test fun largeResponseKeepsAllBytesAfterHeaderEdit() {
        val bytes = Random.nextBytes(600_000)
        f.addRule(modifyRule("h", f.base, "response", SET_X))
        f.addRule(modifyRule("p", f.base, "response", PATCH_A))
        f.server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
        get().use {
            assertEquals("1", it.header("X-R"))
            assertContentEquals(bytes, it.body!!.bytes())
        }
        assertEquals("bodyTooLarge", f.lastErrorReason("p"))
    }

    @Test fun noResponseRuleReturnsSameResponse() {
        val recorder = ChainResponseRecorder()
        f.server.enqueue(MockResponse().setBody("ok"))
        val client =
            f.client {
                addInterceptor(f.interceptor)
                addInterceptor(recorder)
            }
        get(client = client).use { assertSame(recorder.last, it) }
    }

    @Test fun gzipPatchJsonDecodes() {
        f.addRule(modifyRule("r", f.base, "response", PATCH_A))
        f.server.enqueue(gzipResponse("""{"a":1}""".encodeToByteArray()))
        get("Accept-Encoding" to "gzip").use {
            assertNull(it.header("Content-Encoding"))
            assertEquals("""{"a":2}""", it.body!!.string())
        }
    }

    @Test fun gzipLabelPlainBodyNotReadable() {
        f.addRule(modifyRule("r", f.base, "response", PATCH_A))
        f.server.enqueue(MockResponse().setHeader("Content-Encoding", "gzip").setBody("""{"a":1}"""))
        get("Accept-Encoding" to "gzip").use { assertEquals("""{"a":1}""", it.body!!.string()) }
        assertEquals("bodyNotReadable", f.lastErrorReason("r"))
    }

    @Test fun brotliNotReadable() {
        f.addRule(modifyRule("r", f.base, "response", PATCH_A))
        f.server.enqueue(MockResponse().setHeader("Content-Encoding", "br").setBody("raw"))
        get("Accept-Encoding" to "br").use { assertEquals("raw", it.body!!.string()) }
        assertEquals("bodyNotReadable", f.lastErrorReason("r"))
    }

    @Test fun oversizedGzipTooLarge() {
        val compressed = gzip(Random.nextBytes(700_000))
        f.addRule(modifyRule("r", f.base, "response", PATCH_A))
        f.server.enqueue(MockResponse().setHeader("Content-Encoding", "gzip").setBody(Buffer().write(compressed)))
        get("Accept-Encoding" to "gzip").use { assertContentEquals(compressed, it.body!!.bytes()) }
        assertEquals("bodyTooLarge", f.lastErrorReason("r"))
    }

    @Test fun eventStreamIsStreamingAndNotRead() {
        f.addRule(modifyRule("r", f.base, "response", PATCH_A))
        f.server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: 1\n\n"))
        val recorder = ChainResponseRecorder()
        val client =
            f.client {
                addInterceptor(f.interceptor)
                addInterceptor(recorder)
            }
        get(client = client).use {
            // Nothing was read ahead: the source's buffer is still empty.
            assertEquals(
                0,
                recorder.last!!
                    .body!!
                    .source()
                    .buffer.size,
            )
            assertEquals("data: 1\n\n", it.body!!.string())
        }
        assertEquals("streamingBody", f.lastErrorReason("r"))
    }

    @Test fun duplexRequestResponseIsStreamingAndNotRead() {
        f.addRule(modifyRule("r", f.base, "response", PATCH_A))
        val source = CountingSource(Buffer().writeUtf8("data"))
        // OkHttp sends duplex bodies only over HTTP/2: this interceptor answers in place of the server.
        val client =
            f.client {
                addInterceptor(f.interceptor)
                addInterceptor { chain ->
                    Response
                        .Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_2)
                        .code(200)
                        .message("")
                        .body(source.buffer().asResponseBody(null, -1))
                        .build()
                }
            }
        val request =
            Request
                .Builder()
                .url(f.base)
                .post(DuplexBody())
                .build()
        client.newCall(request).execute().use {
            assertEquals(0, source.reads, "the response body was read ahead")
            assertEquals("data", it.body!!.string())
        }
        assertEquals("streamingBody", f.lastErrorReason("r"))
    }

    @Test fun redirectFinalOnly() {
        f.addRule(modifyRule("q", f.base, "request", """[{"op":"setHeader","name":"X-Q","value":"1"}]"""))
        f.addRule(modifyRule("r", f.base, "response", SET_X))
        f.server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/final"))
        f.server.enqueue(MockResponse().setBody("final"))
        get().use {
            assertEquals(200, it.code)
            assertEquals("1", it.header("X-R"))
            assertEquals("final", it.body!!.string())
        }
        assertEquals(1, f.hitCount("q"))
        assertEquals(1, f.hitCount("r"))
    }
}
