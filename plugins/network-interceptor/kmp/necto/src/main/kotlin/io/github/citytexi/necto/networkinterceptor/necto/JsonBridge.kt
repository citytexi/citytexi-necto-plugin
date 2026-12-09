package io.github.citytexi.necto.networkinterceptor.necto

import im.toss.necto.model.NectoJsonValue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs
import kotlin.math.floor

/** Numbers below this magnitude that have no fraction are written as integers. */
private const val LONG_RANGE = 9.223372036854775807E18

/**
 * Necto carries every number as a [Double]. A whole number goes back out as an integer literal, so `200` stays
 * `200` rather than `200.0`; integers past 2^53 are already rounded by Necto.
 */
internal fun NectoJsonValue.toJsonElement(): JsonElement =
    when (this) {
        NectoJsonValue.Null -> JsonNull
        is NectoJsonValue.Bool -> JsonPrimitive(value)
        is NectoJsonValue.Str -> JsonPrimitive(value)
        is NectoJsonValue.Number -> {
            val d = value
            if (d.isFinite() && d == floor(d) && abs(d) < LONG_RANGE) JsonPrimitive(d.toLong()) else JsonPrimitive(d)
        }
        is NectoJsonValue.Array -> JsonArray(values.map { it.toJsonElement() })
        is NectoJsonValue.Object -> JsonObject(members.mapValues { (_, member) -> member.toJsonElement() })
    }

internal fun JsonElement.toNectoJson(): NectoJsonValue =
    when (this) {
        JsonNull -> NectoJsonValue.Null
        is JsonPrimitive ->
            when {
                isString -> NectoJsonValue.Str(content)
                else ->
                    booleanOrNull?.let { NectoJsonValue.Bool(it) }
                        ?: NectoJsonValue.Number(doubleOrNull ?: throw IllegalArgumentException("not a JSON number: $content"))
            }
        is JsonArray -> NectoJsonValue.Array(map { it.toNectoJson() })
        is JsonObject -> NectoJsonValue.Object(mapValues { (_, member) -> member.toNectoJson() })
    }
