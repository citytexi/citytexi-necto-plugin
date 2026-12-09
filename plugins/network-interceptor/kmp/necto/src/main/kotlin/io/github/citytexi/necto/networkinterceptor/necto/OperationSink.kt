package io.github.citytexi.necto.networkinterceptor.necto

import im.toss.necto.model.NectoBridgeError
import im.toss.necto.model.NectoBridgeErrorCode
import im.toss.necto.sdk.NectoRegistrar
import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import io.github.citytexi.necto.networkinterceptor.InvalidInputException
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorCore
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** Where [registerOperations] hands each operation; [name] is relative to `necto.device.`. */
internal interface OperationSink {
    fun handle(
        name: String,
        version: Int,
        inputSchema: JsonObject,
        outputSchema: JsonObject,
        body: suspend (JsonElement) -> JsonElement,
    )

    fun stream(
        name: String,
        version: Int,
        inputSchema: JsonObject,
        outputSchema: JsonObject,
        body: suspend (JsonElement, suspend (JsonElement) -> Unit) -> Unit,
    )
}

private const val DEVICE_PREFIX = "necto.device."

/**
 * Registers every operation of [manifest] (the panel's `manifest.json`) with its binding name, version and
 * schemas, answered by [core]'s handlers. Input the core rejects answers `INVALID_INPUT`.
 * A manifest operation without a handler, or a handler missing from the manifest, is a packaging error and throws.
 */
internal fun registerOperations(
    core: NetworkInterceptorCore,
    manifest: JsonObject,
    sink: OperationSink,
) {
    val handlers = core.handlers
    val once: Map<String, suspend (JsonElement) -> JsonElement> =
        mapOf(
            "rules.list" to { input -> handlers.rulesList(input) },
            "rules.set" to { input -> handlers.rulesSet(input) },
            "rules.remove" to { input -> handlers.rulesRemove(input) },
            "intercepts.resume" to { input -> handlers.interceptsResume(input) },
        )
    val streams: Map<String, suspend (JsonElement, suspend (JsonElement) -> Unit) -> Unit> =
        mapOf(
            "intercepts.observe" to { input, emit -> handlers.interceptsObserve(input).collect { emit(it) } },
        )

    val operations = manifest["operations"] as? List<*> ?: error("manifest has no operations")
    val registered = mutableSetOf<String>()
    for (entry in operations) {
        val operation = entry as? JsonObject ?: error("manifest operation is not an object: $entry")
        val id = operation.string("id")
        val binding = operation.objectAt("binding")
        val bindingName = binding.string("name")
        check(bindingName.startsWith(DEVICE_PREFIX)) { "operation $id binding $bindingName is not a device bridge" }
        val name = bindingName.removePrefix(DEVICE_PREFIX)
        val version =
            (binding["version"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
                ?: error("operation $id has no binding version")
        val inputSchema = operation.objectAt("inputSchema")
        val outputSchema = operation.objectAt("outputSchema")
        when (val kind = operation.string("kind")) {
            "once" -> {
                val body = once[id] ?: error("manifest operation $id (once) has no handler")
                sink.handle(name, version, inputSchema, outputSchema) { input -> answeringInvalidInput { body(input) } }
            }
            "stream" -> {
                val body = streams[id] ?: error("manifest operation $id (stream) has no handler")
                sink.stream(name, version, inputSchema, outputSchema) { input, emit ->
                    answeringInvalidInput { body(input, emit) }
                }
            }
            else -> error("manifest operation $id has unknown kind $kind")
        }
        registered += id
    }
    val missing = (once.keys + streams.keys) - registered
    check(missing.isEmpty()) { "manifest lacks operations $missing" }
}

private inline fun <T> answeringInvalidInput(block: () -> T): T =
    try {
        block()
    } catch (e: InvalidInputException) {
        throw NectoBridgeError(NectoBridgeErrorCode.INVALID_INPUT, e.message ?: "invalid input").apply { initCause(e) }
    }

private fun JsonObject.string(key: String): String =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: error("manifest field $key is not a string")

private fun JsonObject.objectAt(key: String): JsonObject = this[key] as? JsonObject ?: error("manifest field $key is not an object")

/** Hands operations to Necto, converting JSON at the boundary. Logs a name registered twice (Necto then refuses the plugin). */
internal class RegistrarSink(
    private val necto: NectoRegistrar,
    private val logger: InterceptorLogger,
) : OperationSink {
    private val names = HashSet<String>()

    override fun handle(
        name: String,
        version: Int,
        inputSchema: JsonObject,
        outputSchema: JsonObject,
        body: suspend (JsonElement) -> JsonElement,
    ) {
        note(name)
        necto.handle(name, version, inputSchema.toNectoJson(), outputSchema.toNectoJson()) { input ->
            body(input.toJsonElement()).toNectoJson()
        }
    }

    override fun stream(
        name: String,
        version: Int,
        inputSchema: JsonObject,
        outputSchema: JsonObject,
        body: suspend (JsonElement, suspend (JsonElement) -> Unit) -> Unit,
    ) {
        note(name)
        necto.stream(name, version, inputSchema.toNectoJson(), outputSchema.toNectoJson()) { input, out ->
            body(input.toJsonElement()) { out.send(it.toNectoJson()) }
        }
    }

    private fun note(name: String) {
        if (!names.add(name)) {
            logger.log(
                InterceptorLogger.Level.ERROR,
                "operation $name is registered twice; Necto refuses the network-interceptor plugin (NectoSDK.register returns false)",
            )
        }
    }
}
