@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.github.citytexi.necto.networkinterceptor

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Shared fakes for the engine tests. */
internal class FakeConnection(
    initial: Boolean = true,
) : ConnectionState {
    val state = MutableStateFlow(initial)
    override val isConnected: StateFlow<Boolean> get() = state
}

internal class MemoryRuleStorage(
    var bytes: ByteArray? = null,
) : RuleStorage {
    override suspend fun read(): ByteArray? = bytes

    override suspend fun write(bytes: ByteArray) {
        this.bytes = bytes
    }
}

/** Records every report; when [failure] is set, throws it after recording. */
internal class RecordingReporter(
    private val failure: Exception? = null,
) : CallReporter {
    val calls = mutableListOf<InterceptedCall>()

    override fun report(call: InterceptedCall) {
        calls += call
        failure?.let { throw it }
    }
}

internal class RecordingLogger : InterceptorLogger {
    val lines = mutableListOf<String>()
    val entries = mutableListOf<Pair<InterceptorLogger.Level, String>>()

    override fun log(
        level: InterceptorLogger.Level,
        message: String,
    ) {
        lines += message
        entries += level to message
    }
}

internal const val BASE_TIME = 1_765_180_800_000L
internal const val USERS_URL = "https://api.example.com/users/1"

/** Wall clock that follows virtual time; [offsetMilliseconds] simulates the user changing the device clock. */
internal class TestWallClock(
    private val scope: TestScope,
) : Clock {
    var offsetMilliseconds = 0L

    override fun nowEpochMilliseconds(): Long = BASE_TIME + scope.testScheduler.currentTime + offsetMilliseconds
}

internal class EngineFixture(
    val core: NetworkInterceptorCore,
    val connection: FakeConnection,
    val reporter: RecordingReporter,
    val logger: RecordingLogger,
    val wall: TestWallClock,
)

internal fun TestScope.engineFixture(
    connected: Boolean = true,
    startupWaitMilliseconds: Long = 0,
    storage: MemoryRuleStorage = MemoryRuleStorage(),
    reporter: RecordingReporter = RecordingReporter(),
): EngineFixture {
    val connection = FakeConnection(connected)
    val logger = RecordingLogger()
    val clock = TestWallClock(this)
    val core =
        NetworkInterceptorCore(
            storage = storage,
            connection = connection,
            config =
                NetworkInterceptorConfig {
                    this.startupWaitMilliseconds = startupWaitMilliseconds
                    this.reporter = reporter
                    this.logger = logger
                    this.clock = clock
                    timeSource = testScheduler.timeSource
                    scope = backgroundScope
                },
        )
    return EngineFixture(core, connection, reporter, logger, clock)
}

internal fun json(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject

internal suspend fun EngineFixture.addRule(rule: String) {
    core.handlers.rulesSet(json("""{"rule":$rule}"""))
}

internal suspend fun EngineFixture.rule(id: String): JsonObject =
    core.handlers
        .rulesList(JsonObject(emptyMap()))
        .jsonObject["rules"]!!
        .jsonArray
        .map { it.jsonObject }
        .single { (it["id"] as JsonPrimitive).content == id }

internal suspend fun EngineFixture.hitCount(id: String): Long = (rule(id)["hitCount"] as JsonPrimitive).content.toLong()

internal suspend fun EngineFixture.remaining(id: String): Long? = (rule(id)["remaining"] as? JsonPrimitive)?.content?.toLong()

internal suspend fun EngineFixture.lastErrorReason(id: String): String? =
    (rule(id)["lastError"] as? JsonObject)?.let { (it["reason"] as JsonPrimitive).content }

/** Starts an `intercepts.observe` subscriber and returns the events it receives. */
internal fun TestScope.observe(f: EngineFixture): MutableList<JsonObject> {
    val events = mutableListOf<JsonObject>()
    backgroundScope.launch {
        f.core.handlers
            .interceptsObserve(JsonObject(emptyMap()))
            .collect { events += it.jsonObject }
    }
    runCurrent()
    return events
}

internal fun pausedId(event: JsonObject): String = (event["intercept"]!!.jsonObject["id"] as JsonPrimitive).content

internal fun request(
    method: String = "GET",
    url: String = USERS_URL,
    headers: List<Header> = emptyList(),
    body: BodyPresence = BodyPresence.NONE,
): RequestHead =
    RequestHead {
        this.method = method
        this.url = url
        this.headers = headers
        this.body = body
    }

internal fun response(
    status: Int = 200,
    headers: List<Header> = emptyList(),
    body: BodyPresence = BodyPresence.NONE,
): ResponseHead =
    ResponseHead {
        this.status = status
        this.headers = headers
        this.body = body
    }

internal fun captured(
    text: String,
    isTruncated: Boolean = false,
    byteCount: Long? = null,
): CapturedBody = capturedBytes(text.encodeToByteArray(), byteCount, isTruncated)

internal fun capturedBytes(
    bytes: ByteArray,
    byteCount: Long? = null,
    isTruncated: Boolean = false,
): CapturedBody =
    CapturedBody {
        this.bytes = bytes
        this.byteCount = byteCount
        this.isTruncated = isTruncated
    }

internal fun header(
    name: String,
    value: String,
): Header =
    Header {
        this.name = name
        this.value = value
    }

internal fun List<Header>.value(name: String): String? = lastOrNull { it.name.equals(name, ignoreCase = true) }?.value

private fun remainingField(remaining: Long?): String = if (remaining != null) ""","remaining":$remaining""" else ""

internal fun modifyRule(
    id: String,
    target: String,
    operations: String,
    url: String = "https://api.example.com/*",
    remaining: Long? = null,
): String =
    """
    {"id":"$id","enabled":true,"match":{"url":{"type":"glob","value":"$url"}},
     "action":{"type":"modify","target":"$target","operations":$operations}${remainingField(remaining)}}
    """.trimIndent()

internal fun setHeaderOp(
    name: String,
    value: String,
): String = """[{"op":"setHeader","name":"$name","value":"$value"}]"""

internal fun breakpointRule(
    id: String,
    target: String,
    url: String = "https://api.example.com/*",
    remaining: Long? = null,
): String =
    """
    {"id":"$id","enabled":true,"match":{"url":{"type":"glob","value":"$url"}},
     "action":{"type":"breakpoint","target":"$target"}${remainingField(remaining)}}
    """.trimIndent()

/** A rule's `match.url`: [value] read as [type] (`glob` or `exact`). */
internal class UrlMatch(
    val value: String,
    val type: String = "glob",
)

internal fun mockRule(
    id: String,
    status: Int,
    body: String? = null,
    url: UrlMatch = UrlMatch("https://api.example.com/*"),
    remaining: Long? = null,
): String {
    val bodyField = if (body != null) ""","body":{"encoding":"utf8","data":${JsonPrimitive(body)}}""" else ""
    val headers = """[{"name":"Content-Type","value":"application/json"}]"""
    return """
        {"id":"$id","enabled":true,"match":{"url":{"type":"${url.type}","value":"${url.value}"}},
         "action":{"type":"mock","response":{"status":$status,"headers":$headers$bodyField}}${remainingField(remaining)}}
        """.trimIndent()
}
