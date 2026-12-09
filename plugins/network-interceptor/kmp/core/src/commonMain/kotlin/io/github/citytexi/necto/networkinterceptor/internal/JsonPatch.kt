package io.github.citytexi.necto.networkinterceptor.internal

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal class PatchFailure(
    message: String,
) : Exception(message)

/** RFC 6902 JSON Patch over immutable kotlinx trees. Any failure throws [PatchFailure]; nothing is partially applied. */
internal object JsonPatch {
    fun apply(
        doc: JsonElement,
        patch: JsonArray,
    ): JsonElement {
        var current = doc
        for ((i, raw) in patch.withIndex()) {
            val op = raw as? JsonObject ?: fail("patch[$i] is not an object")
            current = applyOne(current, op, i)
        }
        return current
    }

    private fun applyOne(
        doc: JsonElement,
        op: JsonObject,
        i: Int,
    ): JsonElement {
        val name = (op["op"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: fail("patch[$i].op missing")
        val path = JsonPointer.tokens(string(op, "path", i))
        return when (name) {
            "add" -> add(doc, path, value(op, i))
            "remove" -> remove(doc, path)
            "replace" -> {
                // The target must exist; then it is overwritten in place, so array length and key order stay.
                JsonPointer.get(doc, path)
                add(doc, path, value(op, i), replacing = true)
            }
            "move" -> {
                val from = JsonPointer.tokens(string(op, "from", i))
                val moved = JsonPointer.get(doc, from)
                if (from == path) {
                    doc
                } else {
                    if (path.size > from.size && path.subList(0, from.size) == from) fail("patch[$i] moves into its own child")
                    add(remove(doc, from), path, moved)
                }
            }
            "copy" -> add(doc, path, JsonPointer.get(doc, JsonPointer.tokens(string(op, "from", i))))
            "test" -> {
                if (!jsonEquals(JsonPointer.get(doc, path), value(op, i))) fail("patch[$i] test failed")
                doc
            }
            else -> fail("patch[$i] unknown op '$name'")
        }
    }

    private fun fail(message: String): Nothing = throw PatchFailure(message)

    private fun string(
        op: JsonObject,
        key: String,
        i: Int,
    ): String = (op[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: fail("patch[$i].$key missing")

    private fun value(
        op: JsonObject,
        i: Int,
    ): JsonElement = op["value"] ?: fail("patch[$i].value missing")

    private fun add(
        doc: JsonElement,
        path: List<String>,
        v: JsonElement,
        replacing: Boolean = false,
        depth: Int = 0,
    ): JsonElement {
        if (depth == path.size) return v
        val t = path[depth]
        val last = depth == path.size - 1
        return when (doc) {
            is JsonObject -> {
                if (!last && t !in doc) fail("path not found at '$t'")
                JsonObject(LinkedHashMap(doc).also { it[t] = if (last) v else add(doc.getValue(t), path, v, replacing, depth + 1) })
            }
            is JsonArray -> {
                val list = doc.toMutableList()
                if (last) {
                    if (replacing) {
                        list[JsonPointer.index(t, list.size, allowEnd = false)] = v
                    } else {
                        list.add(JsonPointer.index(t, list.size, allowEnd = true), v)
                    }
                } else {
                    val n = JsonPointer.index(t, list.size, allowEnd = false)
                    list[n] = add(list[n], path, v, replacing, depth + 1)
                }
                JsonArray(list)
            }
            else -> fail("path not found at '$t'")
        }
    }

    private fun remove(
        doc: JsonElement,
        path: List<String>,
        depth: Int = 0,
    ): JsonElement {
        if (path.isEmpty()) fail("cannot remove the document root")
        val t = path[depth]
        val last = depth == path.size - 1
        return when (doc) {
            is JsonObject -> {
                val child = doc[t] ?: fail("path not found at '$t'")
                val m = LinkedHashMap(doc)
                if (last) m.remove(t) else m[t] = remove(child, path, depth + 1)
                JsonObject(m)
            }
            is JsonArray -> {
                val list = doc.toMutableList()
                val n = JsonPointer.index(t, list.size, allowEnd = false)
                if (last) list.removeAt(n) else list[n] = remove(list[n], path, depth + 1)
                JsonArray(list)
            }
            else -> fail("path not found at '$t'")
        }
    }

    private fun jsonEquals(
        a: JsonElement,
        b: JsonElement,
    ): Boolean =
        when {
            a is JsonObject && b is JsonObject ->
                a.keys == b.keys && a.all { (k, v) -> jsonEquals(v, b.getValue(k)) }
            a is JsonArray && b is JsonArray ->
                a.size == b.size && a.indices.all { jsonEquals(a[it], b[it]) }
            a is JsonPrimitive && b is JsonPrimitive -> primitiveEquals(a, b)
            else -> false
        }

    /** Numbers compare by value (`1` equals `1.0`); anything else by kind and text. */
    private fun primitiveEquals(
        a: JsonPrimitive,
        b: JsonPrimitive,
    ): Boolean {
        val x = if (a.isString) null else a.content.toDoubleOrNull()
        val y = if (b.isString) null else b.content.toDoubleOrNull()
        return if (x != null && y != null) x == y else a.isString == b.isString && a.content == b.content
    }
}
