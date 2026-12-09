package io.github.citytexi.necto.networkinterceptor.internal

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** RFC 6901 JSON Pointer for [JsonPatch]. Any failure throws [PatchFailure]. */
internal object JsonPointer {
    /** The reference tokens of [pointer], unescaped. */
    fun tokens(pointer: String): List<String> {
        if (pointer.isEmpty()) return emptyList()
        if (!pointer[0].equals('/')) fail("invalid JSON pointer '$pointer'")
        return pointer.substring(1).split('/').map { it.replace("~1", "/").replace("~0", "~") }
    }

    /** The array index [token] names in an array of [size]; with [allowEnd], `-` and [size] name the end. */
    fun index(
        token: String,
        size: Int,
        allowEnd: Boolean,
    ): Int {
        if (allowEnd && token == "-") return size
        if (!isArrayIndex(token)) fail("invalid array index '$token'")
        val n = token.toIntOrNull() ?: fail("invalid array index '$token'")
        if (n > size || (!allowEnd && n == size)) fail("array index $n out of range")
        return n
    }

    /** The value at [path] in [doc]. */
    fun get(
        doc: JsonElement,
        path: List<String>,
    ): JsonElement {
        var cur = doc
        for (t in path) {
            cur =
                when (cur) {
                    is JsonObject -> cur[t] ?: fail("path not found at '$t'")
                    is JsonArray -> cur[index(t, cur.size, allowEnd = false)]
                    else -> fail("path not found at '$t'")
                }
        }
        return cur
    }

    /** RFC 6901 `array-index`: `0`, or digits without a leading zero. */
    private fun isArrayIndex(token: String): Boolean =
        token.isNotEmpty() && token.all { it in '0'..'9' } && !(token.length > 1 && token[0] == '0')

    private fun fail(message: String): Nothing = throw PatchFailure(message)
}
