package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.BodyPresence
import io.github.citytexi.necto.networkinterceptor.CallOutcome
import io.github.citytexi.necto.networkinterceptor.CallReporter
import io.github.citytexi.necto.networkinterceptor.CapturedBody
import io.github.citytexi.necto.networkinterceptor.ConnectionState
import io.github.citytexi.necto.networkinterceptor.InterceptedCall
import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorConfig
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorCore
import io.github.citytexi.necto.networkinterceptor.RequestDecision
import io.github.citytexi.necto.networkinterceptor.RequestHead
import io.github.citytexi.necto.networkinterceptor.RequestStep
import io.github.citytexi.necto.networkinterceptor.ResponseDecision
import io.github.citytexi.necto.networkinterceptor.ResponseHead
import io.github.citytexi.necto.networkinterceptor.ResponseStep
import io.github.citytexi.necto.networkinterceptor.RuleStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

internal class TestConnection : ConnectionState {
    val state = MutableStateFlow(true)
    override val isConnected: StateFlow<Boolean> = state
}

internal class TestStorage : RuleStorage {
    @Volatile var bytes: ByteArray? = null

    override suspend fun read(): ByteArray? = bytes

    override suspend fun write(bytes: ByteArray) {
        this.bytes = bytes
    }
}

internal class RecordingLogger : InterceptorLogger {
    val entries = CopyOnWriteArrayList<Pair<InterceptorLogger.Level, String>>()

    override fun log(
        level: InterceptorLogger.Level,
        message: String,
    ) {
        entries += level to message
    }

    fun warnings(): List<String> = entries.filter { it.first == InterceptorLogger.Level.WARN }.map { it.second }
}

internal class RecordingReporter : CallReporter {
    val calls = CopyOnWriteArrayList<InterceptedCall>()

    override fun report(call: InterceptedCall) {
        calls += call
    }
}

/** [CoreCalls] that forwards to [delegate] and records every `endCall`. */
internal class RecordingCalls(
    private val delegate: CoreCalls,
) : CoreCalls by delegate {
    val ended = CopyOnWriteArrayList<Pair<String, CallOutcome>>()

    override suspend fun beginCall(
        callId: String,
        head: RequestHead,
    ): RequestStep = delegate.beginCall(callId, head)

    override suspend fun provideRequestBody(
        callId: String,
        body: CapturedBody,
    ): RequestDecision = delegate.provideRequestBody(callId, body)

    override suspend fun receiveResponse(
        callId: String,
        head: ResponseHead,
    ): ResponseStep = delegate.receiveResponse(callId, head)

    override suspend fun provideResponseBody(
        callId: String,
        body: CapturedBody,
    ): ResponseDecision = delegate.provideResponseBody(callId, body)

    override suspend fun provideResponseBodyUnavailable(
        callId: String,
        presence: BodyPresence,
    ): ResponseDecision = delegate.provideResponseBodyUnavailable(callId, presence)

    override fun endCall(
        callId: String,
        outcome: CallOutcome,
    ) {
        ended += callId to outcome
        delegate.endCall(callId, outcome)
    }

    fun outcomes(): List<CallOutcome> = ended.map { it.second }
}

/** A core on real time with no startup wait, a MockWebServer, and helpers. Call [close] at the end. */
internal class Fixture(
    configure: NetworkInterceptorConfig.Builder.() -> Unit = {},
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val connection = TestConnection()
    val logger = RecordingLogger()
    val reporter = RecordingReporter()
    val server = MockWebServer().apply { start() }
    val base: String get() = server.url("/").toString()
    val core =
        NetworkInterceptorCore(
            storage = TestStorage(),
            connection = connection,
            config =
                NetworkInterceptorConfig {
                    startupWaitMilliseconds = 0
                    scope = this@Fixture.scope
                    logger = this@Fixture.logger
                    reporter = this@Fixture.reporter
                    configure()
                },
        )
    val calls = RecordingCalls(RealCoreCalls(core))
    val interceptor = NetworkInterceptorOkHttp(calls)

    fun client(block: OkHttpClient.Builder.() -> Unit = { addInterceptor(interceptor) }): OkHttpClient =
        OkHttpClient
            .Builder()
            .readTimeout(10, TimeUnit.SECONDS)
            .apply(block)
            .build()

    fun addRule(rule: String) {
        runBlocking { core.handlers.rulesSet(Json.parseToJsonElement("""{"rule":$rule}""")) }
    }

    private fun rule(id: String): JsonObject =
        runBlocking {
            core.handlers
                .rulesList(JsonObject(emptyMap()))
                .jsonObject["rules"]!!
                .jsonArray
                .map { it.jsonObject }
                .single { (it["id"] as JsonPrimitive).content == id }
        }

    fun hitCount(id: String): Long = (rule(id)["hitCount"] as JsonPrimitive).content.toLong()

    fun lastErrorReason(id: String): String? = (rule(id)["lastError"] as? JsonObject)?.let { (it["reason"] as JsonPrimitive).content }

    /** Subscribes to `intercepts.observe`; breakpoints pause only while someone listens. */
    fun observe(): Channel<JsonObject> {
        val events = Channel<JsonObject>(Channel.UNLIMITED)
        val started = CompletableDeferred<Unit>()
        scope.launch {
            core.handlers
                .interceptsObserve(JsonObject(emptyMap()))
                .onStart { started.complete(Unit) }
                .collect { events.send(it.jsonObject) }
        }
        runBlocking { started.await() }
        // The subscription is counted once the flow body runs, just after onStart.
        Thread.sleep(SUBSCRIBE_SETTLE_MILLISECONDS)
        return events
    }

    fun next(events: Channel<JsonObject>): JsonObject = runBlocking { withTimeout(EVENT_TIMEOUT_MILLISECONDS) { events.receive() } }

    fun resume(input: String) {
        runBlocking { core.handlers.interceptsResume(Json.parseToJsonElement(input)) }
    }

    fun takeRequest(): RecordedRequest = assertNotNull(server.takeRequest(5, TimeUnit.SECONDS), "server got no request")

    fun close() {
        scope.cancel()
        server.shutdown()
    }

    companion object {
        const val SUBSCRIBE_SETTLE_MILLISECONDS = 100L
        const val EVENT_TIMEOUT_MILLISECONDS = 5_000L
    }
}

internal fun pausedId(event: JsonObject): String = (event["intercept"]!!.jsonObject["id"] as JsonPrimitive).content

internal fun modifyRule(
    id: String,
    base: String,
    target: String,
    operations: String,
): String =
    """
    {"id":"$id","enabled":true,"match":{"url":{"type":"glob","value":"$base*"}},
     "action":{"type":"modify","target":"$target","operations":$operations}}
    """.trimIndent()

internal fun mockRule(
    id: String,
    base: String,
    response: String,
): String =
    """
    {"id":"$id","enabled":true,"match":{"url":{"type":"glob","value":"$base*"}},
     "action":{"type":"mock","response":$response}}
    """.trimIndent()

internal fun breakpointRule(
    id: String,
    base: String,
    target: String,
): String =
    """
    {"id":"$id","enabled":true,"match":{"url":{"type":"glob","value":"$base*"}},
     "action":{"type":"breakpoint","target":"$target"}}
    """.trimIndent()

internal const val PATCH_A = """[{"op":"patchJson","patch":[{"op":"replace","path":"/a","value":2}]}]"""

internal fun gzip(bytes: ByteArray): ByteArray =
    ByteArrayOutputStream()
        .also { out ->
            GZIPOutputStream(out).use {
                it.write(bytes)
            }
        }.toByteArray()

/** An interceptor that records the response the chain gave, to compare identities. */
internal class ChainResponseRecorder : Interceptor {
    @Volatile var last: okhttp3.Response? = null

    override fun intercept(chain: Interceptor.Chain): okhttp3.Response = chain.proceed(chain.request()).also { last = it }
}

private const val CONNECTION_RELEASE_LIMIT_MILLISECONDS = 1_000L
private const val CONNECTION_POLL_MILLISECONDS = 10L
private const val LARGE_BODY_BYTES = 1_048_576

/**
 * A body larger than the capture limit: a read-ahead does not reach its end, so only closing the response releases the
 * connection. A small body read to its end releases it by itself and would hide a leak.
 */
internal fun largeResponse(): MockResponse = MockResponse().setBody(Buffer().write(ByteArray(LARGE_BODY_BYTES)))

/** Waits until [client] holds one idle connection: the response it got was closed and its connection released. */
internal fun assertConnectionReleased(client: OkHttpClient) {
    val begin = System.nanoTime()
    while (client.connectionPool.idleConnectionCount() != 1 &&
        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin) < CONNECTION_RELEASE_LIMIT_MILLISECONDS
    ) {
        Thread.sleep(CONNECTION_POLL_MILLISECONDS)
    }
    assertEquals(1, client.connectionPool.idleConnectionCount(), "the response was not closed")
}
