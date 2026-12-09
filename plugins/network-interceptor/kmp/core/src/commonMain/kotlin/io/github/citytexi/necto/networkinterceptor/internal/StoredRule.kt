package io.github.citytexi.necto.networkinterceptor.internal

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A rule plus its output-only state, as kept in the store and on disk. */
internal class StoredRule(
    val rule: JsonObject,
    val hitCount: Long,
    val lastHitAtMilliseconds: Long?,
    val lastError: JsonObject?,
    /** Unknown per-entry fields of the stored file, kept verbatim. */
    val extra: JsonObject = JsonObject(emptyMap()),
) {
    val id: String get() = (rule["id"] as JsonPrimitive).content

    /** Contract section 5: the rule merged with its output-only fields. */
    fun toOutput(): JsonObject =
        JsonObject(
            LinkedHashMap<String, JsonElement>(rule).apply {
                put("hitCount", JsonPrimitive(hitCount))
                lastHitAtMilliseconds?.let { put("lastHitAtMilliseconds", JsonPrimitive(it)) }
                lastError?.let { put("lastError", it) }
            },
        )
}
