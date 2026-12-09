package io.github.citytexi.necto.networkinterceptor.necto

import io.github.citytexi.necto.networkinterceptor.CallReporter
import io.github.citytexi.necto.networkinterceptor.Clock
import io.github.citytexi.necto.networkinterceptor.ConnectionState
import io.github.citytexi.necto.networkinterceptor.Header
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorConfig
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorCore
import io.github.citytexi.necto.networkinterceptor.RuleStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File

internal class MemoryRuleStorage : RuleStorage {
    var bytes: ByteArray? = null

    override suspend fun read(): ByteArray? = bytes

    override suspend fun write(bytes: ByteArray) {
        this.bytes = bytes
    }
}

internal class FakeConnection(
    initial: Boolean = true,
) : ConnectionState {
    val state = MutableStateFlow(initial)
    override val isConnected: StateFlow<Boolean> get() = state
}

internal const val BASE_TIME = 1_765_180_800_000L

internal fun testCore(
    scope: CoroutineScope,
    reporter: CallReporter? = null,
): NetworkInterceptorCore =
    NetworkInterceptorCore(
        storage = MemoryRuleStorage(),
        connection = FakeConnection(true),
        config =
            NetworkInterceptorConfig {
                startupWaitMilliseconds = 0
                this.reporter = reporter
                clock =
                    object : Clock {
                        override fun nowEpochMilliseconds(): Long = BASE_TIME
                    }
                this.scope = scope
            },
    )

internal fun repoFile(property: String): File =
    File(requireNotNull(System.getProperty(property)) { "system property $property is not set by Gradle" })

internal fun repoManifest(): JsonObject = Json.parseToJsonElement(repoFile("networkInterceptor.manifest").readText()).jsonObject

internal fun json(text: String): JsonElement = Json.parseToJsonElement(text)

/** Records what [registerOperations] hands to Necto. */
internal class RecordingSink : OperationSink {
    class Once(
        val version: Int,
        val inputSchema: JsonObject,
        val outputSchema: JsonObject,
        val body: suspend (JsonElement) -> JsonElement,
    )

    class Stream(
        val version: Int,
        val inputSchema: JsonObject,
        val outputSchema: JsonObject,
        val body: suspend (JsonElement, suspend (JsonElement) -> Unit) -> Unit,
    )

    val once = LinkedHashMap<String, Once>()
    val streams = LinkedHashMap<String, Stream>()

    override fun handle(
        name: String,
        version: Int,
        inputSchema: JsonObject,
        outputSchema: JsonObject,
        body: suspend (JsonElement) -> JsonElement,
    ) {
        once[name] = Once(version, inputSchema, outputSchema, body)
    }

    override fun stream(
        name: String,
        version: Int,
        inputSchema: JsonObject,
        outputSchema: JsonObject,
        body: suspend (JsonElement, suspend (JsonElement) -> Unit) -> Unit,
    ) {
        streams[name] = Stream(version, inputSchema, outputSchema, body)
    }
}

internal const val PREFIX = "network-interceptor."

internal fun header(
    name: String,
    value: String,
): Header =
    Header {
        this.name = name
        this.value = value
    }
