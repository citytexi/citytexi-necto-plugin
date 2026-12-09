package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.Header
import io.github.citytexi.necto.networkinterceptor.InvalidInputException
import kotlinx.serialization.json.JsonArray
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

private fun asciiLower(s: String): String = buildString(s.length) { for (c in s) append(if (c in 'A'..'Z') c + ASCII_CASE_OFFSET else c) }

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
    val failure = operations.withIndex().firstNotNullOfOrNull { (i, raw) -> applyOperation(m, raw as? JsonObject, i) }
    return failure ?: OperationResult.Applied(m)
}

/** Applies the operation at [index] to [m] in place. Null when it applied, else the failure of the whole rule. */
private fun applyOperation(
    m: Message,
    op: JsonObject?,
    index: Int,
): OperationResult.Failed? {
    val name = op?.str("op")
    if (op == null || name == null) return unsupported(index, name)
    return when (name) {
        "setStatus" -> setStatus(m, op, index)
        "setHeader" -> setHeader(m, op, index)
        "removeHeader" -> removeHeader(m, op, index)
        "replaceBody" -> replaceBody(m, op, index)
        "patchJson" ->
            when (val patch = op["patch"]) {
                is JsonArray -> JsonBodyPatch.apply(m, patch)
                else -> unsupported(index, name)
            }
        else -> unsupported(index, name)
    }
}

private fun setStatus(
    m: Message,
    op: JsonObject,
    index: Int,
): OperationResult.Failed? {
    val p = op["value"] as? JsonPrimitive
    val v = if (p == null || p.isString) null else p.content.toIntOrNull()
    if (v == null || v !in MIN_STATUS..MAX_STATUS) return unsupported(index, "setStatus")
    m.status = v
    return null
}

private fun setHeader(
    m: Message,
    op: JsonObject,
    index: Int,
): OperationResult.Failed? {
    val hn = op.str("name")
    val hv = op.str("value")
    if (hn == null || hv == null) return unsupported(index, "setHeader")
    val key = asciiLower(hn)
    m.headers = m.headers.filter { asciiLower(it.name) != key } +
        Header {
            this.name = hn
            this.value = hv
        }
    return null
}

private fun removeHeader(
    m: Message,
    op: JsonObject,
    index: Int,
): OperationResult.Failed? {
    val name = op.str("name") ?: return unsupported(index, "removeHeader")
    val key = asciiLower(name)
    m.headers = m.headers.filter { asciiLower(it.name) != key }
    return null
}

private fun replaceBody(
    m: Message,
    op: JsonObject,
    index: Int,
): OperationResult.Failed? {
    val body = op["body"] as? JsonObject ?: return unsupported(index, "replaceBody")
    val bytes =
        runCatchingNonFatal { Validator.decodeBody(body) }
            .getOrElse { e -> if (e is InvalidInputException) null else throw e }
    if (bytes != null) m.body = BodyState.Bytes(bytes, isTruncated = false)
    return if (bytes == null) unsupported(index, "replaceBody") else null
}

/** The failure for the operation at [index] whose `op` is [name] (null when missing or not a string). */
private fun unsupported(
    index: Int,
    name: String?,
): OperationResult.Failed =
    OperationResult.Failed("unsupportedOperation", "Unsupported or malformed operation at index $index: ${name ?: "?"}")

/** The `setStatus` values allowed: three digits. */
private const val MIN_STATUS = 100
private const val MAX_STATUS = 999

/** `'a' - 'A'` in ASCII. */
private const val ASCII_CASE_OFFSET = 32
