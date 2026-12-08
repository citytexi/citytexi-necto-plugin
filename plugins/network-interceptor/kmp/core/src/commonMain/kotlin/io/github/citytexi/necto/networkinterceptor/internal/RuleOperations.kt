package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.Header
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal sealed interface BodyState {
    object Absent : BodyState
    class Bytes(val bytes: ByteArray, val isTruncated: Boolean) : BodyState
    object Streaming : BodyState
    object NotReadable : BodyState

    /** Body exists and is readable but was not buffered. Content operations on it are an engine bug. */
    object NotCaptured : BodyState
}

internal class Message(var status: Int?, var headers: List<Header>, var body: BodyState) {
    fun copy(): Message = Message(status, headers, body)
}

internal sealed interface OperationResult {
    class Applied(val message: Message) : OperationResult
    class Failed(val reason: String, val message: String) : OperationResult
}

internal fun needsBodyContent(operations: JsonArray): Boolean =
    operations.any { ((it as? JsonObject)?.get("op") as? JsonPrimitive)?.content == "patchJson" }

private fun asciiLower(s: String): String =
    buildString(s.length) { for (c in s) append(if (c in 'A'..'Z') c + 32 else c) }

/** Applies operations to a copy of [target]; the original is never changed. Any failure discards the copy. */
internal fun applyOperations(target: Message, operations: JsonArray): OperationResult {
    val m = target.copy()
    for (raw in operations) {
        val op = raw as? JsonObject ?: continue
        when ((op["op"] as? JsonPrimitive)?.content) {
            "setStatus" -> (op["value"] as? JsonPrimitive)?.content?.toIntOrNull()?.let { m.status = it }
            "setHeader" -> {
                val name = (op["name"] as? JsonPrimitive)?.content ?: continue
                val value = (op["value"] as? JsonPrimitive)?.content ?: continue
                val key = asciiLower(name)
                m.headers = m.headers.filter { asciiLower(it.name) != key } + Header(name, value)
            }
            "removeHeader" -> {
                val key = asciiLower((op["name"] as? JsonPrimitive)?.content ?: continue)
                m.headers = m.headers.filter { asciiLower(it.name) != key }
            }
            "replaceBody" -> {
                val body = op["body"] as? JsonObject ?: continue
                m.body = BodyState.Bytes(Validator.decodeBody(body), isTruncated = false)
            }
            "patchJson" -> {
                val patch = op["patch"] as? JsonArray ?: continue
                patchBody(m, patch)?.let { return it }
            }
        }
    }
    return OperationResult.Applied(m)
}

private fun patchBody(m: Message, patch: JsonArray): OperationResult.Failed? {
    val bytes = when (val b = m.body) {
        BodyState.NotCaptured -> throw IllegalStateException("patchJson needs buffered body but body was not captured")
        BodyState.Streaming -> return OperationResult.Failed("streamingBody", "Body is streaming and was not read")
        BodyState.NotReadable -> return OperationResult.Failed("bodyNotReadable", "Adapter cannot read this body")
        BodyState.Absent -> return OperationResult.Failed("bodyNotJson", "No body to patch")
        is BodyState.Bytes -> {
            if (b.isTruncated) return OperationResult.Failed("bodyTooLarge", "Body exceeds the capture limit")
            b.bytes
        }
    }
    val doc = try {
        Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true))
    } catch (e: Exception) {
        return OperationResult.Failed("bodyNotJson", "Body is not UTF-8 JSON")
    }
    val patched = try {
        JsonPatch.apply(doc, patch)
    } catch (e: PatchFailure) {
        return OperationResult.Failed("patchFailed", e.message ?: "Patch failed")
    }
    m.body = BodyState.Bytes(Json.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), patched).encodeToByteArray(), isTruncated = false)
    return null
}
