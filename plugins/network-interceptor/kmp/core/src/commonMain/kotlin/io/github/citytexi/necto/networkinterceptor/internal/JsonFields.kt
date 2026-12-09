package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.InvalidInputException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Typed reads of JSON input fields for [Validator]; every failure is an [InvalidInputException]. */
internal object JsonFields {
    fun onlyKeys(
        o: JsonObject,
        allowed: Set<String>,
        where: String,
    ) {
        val extra = o.keys.firstOrNull { it !in allowed }
        if (extra != null) fail("$where: field not allowed here: $extra")
    }

    fun requireKey(
        o: JsonObject,
        key: String,
        what: String,
    ): JsonElement = o[key] ?: fail("$what requires $key")

    fun obj(
        e: JsonElement?,
        where: String,
    ): JsonObject = e as? JsonObject ?: fail("$where must be an object")

    fun array(
        e: JsonElement?,
        where: String,
    ): JsonArray = e as? JsonArray ?: fail("$where must be an array")

    fun str(
        e: JsonElement?,
        where: String,
    ): String {
        val p = e as? JsonPrimitive
        if (p == null || !p.isString) fail("$where must be a string")
        return p.content
    }

    fun fail(message: String): Nothing = throw InvalidInputException(message)
}
