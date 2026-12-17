package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.CallOutcome
import io.github.citytexi.necto.networkinterceptor.InterceptedCall
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val RELEASE_LIMIT_MILLISECONDS = 1_000L
private const val RESULT_TIMEOUT_SECONDS = 5L
private const val POLL_MILLISECONDS = 10L
private const val LARGE_BODY_BYTES = 1_048_576

/** What a call on another thread ended with. */
private class Outcome(
    val code: Int?,
    val body: ByteArray?,
    val error: Throwable?,
)

class BreakpointTest {
    private var fixture: Fixture? = null

    private fun fixture(configure: io.github.citytexi.necto.networkinterceptor.NetworkInterceptorConfig.Builder.() -> Unit = {}): Fixture =
        Fixture(configure).also { fixture = it }

    @AfterTest fun tearDown() {
        fixture?.close()
    }

    /** Starts [request] on its own thread; [thread] is that thread. */
    private class Running(
        val call: Call,
        val thread: Thread,
        val result: CompletableFuture<Outcome>,
    ) {
        fun await(): Outcome = result.get(RESULT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }

    private fun start(
        f: Fixture,
        request: Request,
        client: OkHttpClient = f.client(),
    ): Running {
        val call = client.newCall(request)
        val result = CompletableFuture<Outcome>()
        val worker =
            thread {
                val outcome =
                    try {
                        call.execute().use { Outcome(it.code, it.body!!.bytes(), null) }
                    } catch (e: IOException) {
                        Outcome(null, null, e)
                    }
                result.complete(outcome)
            }
        return Running(call, worker, result)
    }

    private fun elapsedMillis(since: Long) = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - since)

    private fun ended(
        f: Fixture,
        events: Channel<JsonObject>,
    ): String = (f.next(events)["reason"] as JsonPrimitive).content

    @Test fun requestBreakpointContinueWithEdit() {
        val f = fixture()
        f.addRule(breakpointRule("bp", f.base, "request"))
        val events = f.observe()
        f.server.enqueue(MockResponse().setBody("ok"))
        val running =
            start(
                f,
                Request
                    .Builder()
                    .url(f.base)
                    .post("original".toRequestBody("text/plain".toMediaType()))
                    .build(),
            )
        val paused = f.next(events)
        val body = paused["intercept"]!!.jsonObject["request"]!!.jsonObject["body"]!!.jsonObject
        assertEquals(JsonPrimitive("original"), body["data"])
        f.resume(
            """{"interceptId":"${pausedId(paused)}","action":"continue","request":{
            "headers":[{"name":"X-Edited","value":"1"},{"name":"Content-Type","value":"text/plain"}],
            "body":{"encoding":"utf8","data":"edited"}}}""",
        )
        assertEquals(200, running.await().code)
        val sent = f.takeRequest()
        assertEquals("1", sent.getHeader("X-Edited"))
        assertEquals("edited", sent.body.readUtf8())
        assertEquals(1, f.hitCount("bp"))
    }

    @Test fun postBreakpointHeaderEditKeepsBody() {
        val f = fixture()
        f.addRule(breakpointRule("bp", f.base, "request"))
        val events = f.observe()
        f.server.enqueue(MockResponse().setBody("ok"))
        val running =
            start(
                f,
                Request
                    .Builder()
                    .url(f.base)
                    .post("original".toRequestBody("text/plain".toMediaType()))
                    .build(),
            )
        val paused = f.next(events)
        f.resume(
            """{"interceptId":"${pausedId(paused)}","action":"continue","request":{
            "headers":[{"name":"X-Edited","value":"1"},{"name":"Content-Type","value":"text/plain"}]}}""",
        )
        assertEquals(200, running.await().code)
        val sent = f.takeRequest()
        assertEquals("1", sent.getHeader("X-Edited"))
        assertEquals("original", sent.body.readUtf8())
    }

    @Test fun responseBreakpointContinueWithEdit() {
        val f = fixture()
        f.addRule(breakpointRule("bp", f.base, "response"))
        val events = f.observe()
        f.server.enqueue(MockResponse().setBody("ok"))
        val running = start(f, Request.Builder().url(f.base).build())
        f.resume("""{"interceptId":"${pausedId(f.next(events))}","action":"continue","response":{"status":503}}""")
        val outcome = running.await()
        assertEquals(503, outcome.code)
        assertEquals("ok", outcome.body!!.decodeToString())
    }

    @Test fun largeResponseBreakpointContinueKeepsAllBytes() {
        val f = fixture()
        val bytes = Random.nextBytes(600_000)
        f.addRule(breakpointRule("bp", f.base, "response"))
        val events = f.observe()
        f.server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
        val running = start(f, Request.Builder().url(f.base).build())
        f.resume("""{"interceptId":"${pausedId(f.next(events))}","action":"continue"}""")
        assertContentEquals(bytes, running.await().body)
    }

    /** Waits until [client] holds one idle connection: the response it got was closed and its connection released. */
    private fun assertConnectionReleased(client: OkHttpClient) {
        val begin = System.nanoTime()
        while (client.connectionPool.idleConnectionCount() != 1 && elapsedMillis(begin) < RELEASE_LIMIT_MILLISECONDS) {
            Thread.sleep(POLL_MILLISECONDS)
        }
        assertEquals(1, client.connectionPool.idleConnectionCount(), "the response was not closed")
    }

    /**
     * A body larger than the capture limit: the read-ahead does not reach its end, so only closing the response
     * releases the connection. A small body read to its end releases it by itself and would hide a leak.
     */
    private fun largeResponse() = MockResponse().setBody(Buffer().write(ByteArray(LARGE_BODY_BYTES)))

    @Test fun responseBreakpointAbortClosesResponse() {
        val f = fixture()
        f.addRule(breakpointRule("bp", f.base, "response"))
        val events = f.observe()
        f.server.enqueue(largeResponse())
        val client = f.client()
        val running = start(f, Request.Builder().url(f.base).build(), client)
        f.resume("""{"interceptId":"${pausedId(f.next(events))}","action":"abort"}""")
        assertIs<NetworkInterceptorAbortedException>(running.await().error)
        assertEquals(listOf(CallOutcome.FAILED), f.calls.outcomes())
        assertConnectionReleased(client)
    }

    @Test fun cancelWhileResponsePausedClosesResponse() {
        val f = fixture()
        f.addRule(breakpointRule("bp", f.base, "response"))
        val events = f.observe()
        f.server.enqueue(largeResponse())
        val client = f.client()
        val running = start(f, Request.Builder().url(f.base).build(), client)
        f.next(events)
        running.call.cancel()
        assertIs<IOException>(running.await().error)
        assertEquals("cancelled", ended(f, events))
        assertEquals(listOf(CallOutcome.CANCELLED), f.calls.outcomes())
        // A canceled call's connection is not pooled again; the response must still be closed, not left open.
        assertEquals(0, client.connectionPool.connectionCount() - client.connectionPool.idleConnectionCount())
    }

    @Test fun breakpointAbort() {
        val f = fixture()
        f.addRule(breakpointRule("bp", f.base, "request"))
        val events = f.observe()
        val running = start(f, Request.Builder().url(f.base).build())
        f.resume("""{"interceptId":"${pausedId(f.next(events))}","action":"abort"}""")
        val error = running.await().error
        assertIs<NetworkInterceptorAbortedException>(error)
        assertTrue(error.message!!.contains("network-interceptor"), error.message)
        assertEquals(0, f.server.requestCount)
        assertEquals(listOf(CallOutcome.FAILED), f.calls.outcomes())
    }

    @Test fun enqueueAbortGoesToOnFailure() {
        val f = fixture()
        f.addRule(breakpointRule("bp", f.base, "request"))
        val events = f.observe()
        val failure = CompletableFuture<IOException>()
        f.client().newCall(Request.Builder().url(f.base).build()).enqueue(
            object : Callback {
                override fun onFailure(
                    call: Call,
                    e: IOException,
                ) {
                    failure.complete(e)
                }

                override fun onResponse(
                    call: Call,
                    response: Response,
                ) {
                    response.close()
                    failure.completeExceptionally(AssertionError("expected a failure"))
                }
            },
        )
        f.resume("""{"interceptId":"${pausedId(f.next(events))}","action":"abort"}""")
        assertIs<NetworkInterceptorAbortedException>(failure.get(RESULT_TIMEOUT_SECONDS, TimeUnit.SECONDS))
    }

    @Test fun editedGetWithBodyRefused() {
        val f = fixture()
        f.addRule(breakpointRule("bp", f.base, "request"))
        val events = f.observe()
        val running =
            start(
                f,
                Request
                    .Builder()
                    .url(f.base)
                    .post("x".toRequestBody())
                    .build(),
            )
        f.resume("""{"interceptId":"${pausedId(f.next(events))}","action":"continue","request":{"method":"GET"}}""")
        assertIs<NetworkInterceptorAbortedException>(running.await().error)
        assertEquals(listOf(CallOutcome.FAILED), f.calls.outcomes())
    }

    @Test fun breakpointWithoutSubscriberPasses() {
        val f = fixture()
        f.addRule(breakpointRule("bp", f.base, "request"))
        f.server.enqueue(MockResponse().setBody("ok"))
        assertEquals(200, start(f, Request.Builder().url(f.base).build()).await().code)
        assertEquals(0, f.hitCount("bp"))
    }

    @Test fun breakpointTimeoutProceedsOriginal() {
        val f = fixture { breakpointTimeoutMilliseconds = 200 }
        f.addRule(breakpointRule("bp", f.base, "request"))
        val events = f.observe()
        f.server.enqueue(MockResponse().setBody("ok"))
        val begin = System.nanoTime()
        val running =
            start(
                f,
                Request
                    .Builder()
                    .url(f.base)
                    .header("X-A", "original")
                    .build(),
            )
        f.next(events)
        assertEquals("timeout", ended(f, events))
        assertEquals(200, running.await().code)
        assertTrue(elapsedMillis(begin) < RELEASE_LIMIT_MILLISECONDS, "took ${elapsedMillis(begin)} ms")
        assertEquals("original", f.takeRequest().getHeader("X-A"))
    }

    @Test fun disconnectReleasesWaiting() {
        val f = fixture()
        f.addRule(breakpointRule("bp", f.base, "request"))
        val events = f.observe()
        f.server.enqueue(MockResponse().setBody("ok"))
        val running = start(f, Request.Builder().url(f.base).build())
        f.next(events)
        val begin = System.nanoTime()
        f.connection.state.value = false
        assertEquals("disconnected", ended(f, events))
        assertEquals(200, running.await().code)
        assertTrue(elapsedMillis(begin) < RELEASE_LIMIT_MILLISECONDS, "took ${elapsedMillis(begin)} ms")
    }

    @Test fun notConnectedSkipsRules() {
        val f = fixture()
        f.connection.state.value = false
        f.addRule(mockRule("m", f.base, """{"status":201}"""))
        f.server.enqueue(MockResponse().setBody("server"))
        assertEquals("server", start(f, Request.Builder().url(f.base).build()).await().body!!.decodeToString())
        assertEquals(0, f.hitCount("m"))
    }

    @Test fun cancelWhilePausedEndsCancelledOnce() {
        val f = fixture()
        f.addRule(breakpointRule("bp", f.base, "request"))
        val events = f.observe()
        val running = start(f, Request.Builder().url(f.base).build())
        f.next(events)
        val begin = System.nanoTime()
        running.call.cancel()
        val error = running.await().error
        assertIs<IOException>(error)
        assertTrue(elapsedMillis(begin) < RELEASE_LIMIT_MILLISECONDS, "took ${elapsedMillis(begin)} ms")
        assertEquals("cancelled", ended(f, events))
        assertEquals(listOf(CallOutcome.CANCELLED), f.calls.outcomes())
    }

    @Test fun interruptWhilePausedEndsCancelledOnce() {
        val f = fixture()
        f.addRule(breakpointRule("bp", f.base, "request"))
        val events = f.observe()
        val running = start(f, Request.Builder().url(f.base).build())
        val id = pausedId(f.next(events))
        val begin = System.nanoTime()
        running.thread.interrupt()
        assertIs<InterruptedIOException>(running.await().error)
        assertTrue(elapsedMillis(begin) < RELEASE_LIMIT_MILLISECONDS, "took ${elapsedMillis(begin)} ms")
        assertEquals("cancelled", ended(f, events))
        assertEquals(listOf(CallOutcome.CANCELLED), f.calls.outcomes())
        // A new subscriber gets no stale `paused` for the ended breakpoint.
        val later = f.observe()
        val stale = runBlocking { withTimeoutOrNull(300) { later.receive() } }
        assertNull(stale, "unexpected event for $id: $stale")
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun blockedMainThreadStillResumes() {
        val f = fixture()
        f.addRule(breakpointRule("bp", f.base, "request"))
        val events = f.observe()
        f.server.enqueue(MockResponse().setBody("ok"))
        val executor = Executors.newSingleThreadExecutor()
        val main = executor.asCoroutineDispatcher()
        Dispatchers.setMain(main)
        try {
            val result = CompletableFuture<Int>()
            CoroutineScope(Dispatchers.Main).launch {
                // Blocks the main thread inside OkHttp's execute() until the breakpoint resumes.
                result.complete(
                    f
                        .client()
                        .newCall(Request.Builder().url(f.base).build())
                        .execute()
                        .use { it.code },
                )
            }
            f.resume("""{"interceptId":"${pausedId(f.next(events))}","action":"continue"}""")
            assertEquals(200, result.get(RESULT_TIMEOUT_SECONDS, TimeUnit.SECONDS))
        } finally {
            Dispatchers.resetMain()
            main.close()
        }
    }

    @Test fun hitCallIsReported() {
        val f = fixture()
        f.addRule(modifyRule("r", f.base, "request", """[{"op":"setHeader","name":"X-R","value":"1"}]"""))
        f.server.enqueue(MockResponse().setBody("ok"))
        start(f, Request.Builder().url(f.base).build()).await()
        val reported: List<InterceptedCall> = f.reporter.calls
        assertEquals(2, reported.size)
        assertEquals(1, reported.map { it.id }.toSet().size)
        assertTrue(reported.all { it.requestHeaders.any { h -> h.name == "X-R" } })
    }
}
