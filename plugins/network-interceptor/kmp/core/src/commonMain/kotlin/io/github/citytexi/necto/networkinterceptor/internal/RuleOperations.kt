package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.Header
import io.github.citytexi.necto.networkinterceptor.InvalidInputException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal sealed interface BodyState {
    object Absent : BodyState

    class Bytes(
        val bytes: ByteArray,
        val isTruncated: Boolean,
    ) : BodyState

    object Streaming : BodyState

    object NotReadable : BodyState

    /** Body exists and is readable but was not buffered. Content operations on it are an engine bug. */
    object NotCaptured : BodyState
}

internal class Message(
    var status: Int?,
    var headers: List<Header>,
    var body: BodyState,
) {
    fun copy(): Message = Message(status, headers, body)
}

internal sealed interface OperationResult {
    class Applied(
        val message: Message,
    ) : OperationResult

    class Failed(
        val reason: String,
        val message: String,
    ) : OperationResult
}

internal fun needsBodyContent(operations: JsonArray): Boolean =
    operations.any { ((it as? JsonObject)?.get("op") as? JsonPrimitive)?.content == "patchJson" }

private fun asciiLower(s: String): String = buildString(s.length) { for (c in s) append(if (c in 'A'..'Z') c + 32 else c) }

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * Applies operations to a copy of [target]; the original is never changed. Any failure discards the copy.
 * Unknown ops and ops with missing or malformed fields fail the whole rule with `unsupportedOperation`.
 */
internal fun applyOperations(
    target: Message,
    operations: JsonArray,
): OperationResult {
    val m = target.copy()
    for ((i, raw) in operations.withIndex()) {
        val op = raw as? JsonObject
        val name = op?.str("op")

        fun unsupported(): OperationResult =
            OperationResult.Failed("unsupportedOperation", "Unsupported or malformed operation at index $i: ${name ?: "?"}")
        if (op == null || name == null) return unsupported()
        when (name) {
            "setStatus" -> {
                val p = op["value"] as? JsonPrimitive
                val v = if (p == null || p.isString) null else p.content.toIntOrNull()
                if (v == null || v !in 100..999) return unsupported()
                m.status = v
            }
            "setHeader" -> {
                val hn = op.str("name") ?: return unsupported()
                val hv = op.str("value") ?: return unsupported()
                val key = asciiLower(hn)
                m.headers = m.headers.filter { asciiLower(it.name) != key } +
                    Header {
                        this.name = hn
                        this.value = hv
                    }
            }
            "removeHeader" -> {
                val key = asciiLower(op.str("name") ?: return unsupported())
                m.headers = m.headers.filter { asciiLower(it.name) != key }
            }
            "replaceBody" -> {
                val body = op["body"] as? JsonObject ?: return unsupported()
                val bytes =
                    try {
                        Validator.decodeBody(body)
                    } catch (e: InvalidInputException) {
                        return unsupported()
                    }
                m.body = BodyState.Bytes(bytes, isTruncated = false)
            }
            "patchJson" -> {
                val patch = op["patch"] as? JsonArray ?: return unsupported()
                patchBody(m, patch)?.let { return it }
            }
            else -> return unsupported()
        }
    }
    return OperationResult.Applied(m)
}

private fun patchBody(
    m: Message,
    patch: JsonArray,
): OperationResult.Failed? {
    val bytes =
        when (val b = m.body) {
            BodyState.NotCaptured -> throw IllegalStateException("patchJson needs buffered body but body was not captured")
            BodyState.Streaming -> return OperationResult.Failed("streamingBody", "Body is streaming and was not read")
            BodyState.NotReadable -> return OperationResult.Failed("bodyNotReadable", "Adapter cannot read this body")
            BodyState.Absent -> return OperationResult.Failed("bodyNotJson", "No body to patch")
            is BodyState.Bytes -> {
                if (b.isTruncated) return OperationResult.Failed("bodyTooLarge", "Body exceeds the capture limit")
                b.bytes
            }
        }
    val doc =
        try {
            Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true))
        } catch (e: Exception) {
            return OperationResult.Failed("bodyNotJson", "Body is not UTF-8 JSON")
        }
    val patched =
        try {
            JsonPatch.apply(doc, patch)
        } catch (e: PatchFailure) {
            return OperationResult.Failed("patchFailed", e.message ?: "Patch failed")
        }
    m.body = BodyState.Bytes(Json.encodeToString(JsonElement.serializer(), patched).encodeToByteArray(), isTruncated = false)
    return null
}
