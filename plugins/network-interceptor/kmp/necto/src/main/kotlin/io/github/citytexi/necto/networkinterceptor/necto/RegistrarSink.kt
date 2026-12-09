package io.github.citytexi.necto.networkinterceptor.necto

import im.toss.necto.sdk.NectoRegistrar
import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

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
