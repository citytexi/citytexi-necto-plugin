package io.github.citytexi.necto.networkinterceptor.internal

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement

/** The `patchJson` operation: an RFC 6902 patch over a captured UTF-8 JSON body. */
internal object JsonBodyPatch {
    /** Patches the body of [m] in place. Null when it applied, else the failure of the whole rule. */
    fun apply(
        m: Message,
        patch: JsonArray,
    ): OperationResult.Failed? {
        val body = m.body
        val failure = bodyFailure(body)
        return if (failure == null && body is BodyState.Bytes) patchBytes(m, body.bytes, patch) else failure
    }

    /** Why [body] cannot be patched, or null when it is complete captured bytes. */
    private fun bodyFailure(body: BodyState): OperationResult.Failed? =
        when (body) {
            BodyState.NotCaptured -> error("patchJson needs buffered body but body was not captured")
            BodyState.Streaming -> OperationResult.Failed("streamingBody", "Body is streaming and was not read")
            BodyState.NotReadable -> OperationResult.Failed("bodyNotReadable", "Adapter cannot read this body")
            BodyState.Absent -> OperationResult.Failed("bodyNotJson", "No body to patch")
            is BodyState.Bytes ->
                if (body.isTruncated) OperationResult.Failed("bodyTooLarge", "Body exceeds the capture limit") else null
        }

    private fun patchBytes(
        m: Message,
        bytes: ByteArray,
        patch: JsonArray,
    ): OperationResult.Failed? {
        val doc =
            runCatchingNonFatal { Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)) }
                .getOrNull()
        return if (doc == null) OperationResult.Failed("bodyNotJson", "Body is not UTF-8 JSON") else patchDocument(m, doc, patch)
    }

    private fun patchDocument(
        m: Message,
        doc: JsonElement,
        patch: JsonArray,
    ): OperationResult.Failed? =
        try {
            val patched = JsonPatch.apply(doc, patch)
            m.body = BodyState.Bytes(Json.encodeToString(JsonElement.serializer(), patched).encodeToByteArray(), isTruncated = false)
            null
        } catch (e: PatchFailure) {
            OperationResult.Failed("patchFailed", e.message ?: "Patch failed")
        }
}
