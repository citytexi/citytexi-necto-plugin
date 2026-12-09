package io.github.citytexi.necto.networkinterceptor.internal

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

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

internal class DecodedStorage(
    val formatVersion: Long,
    val rules: List<StoredRule>,
    /** Unknown top-level fields, kept verbatim. */
    val extra: JsonObject,
)

/** Disk format (contract section 8): `{ "formatVersion": 1, "rules": [ { "rule", "hitCount", ... } ] }`. */
internal object StorageFormat {
    const val CURRENT_VERSION = 1L

    private val KNOWN_TOP = setOf("formatVersion", "rules")
    private val KNOWN_ENTRY = setOf("rule", "hitCount", "lastHitAtMilliseconds", "lastError")

    fun encode(
        rules: List<StoredRule>,
        extra: JsonObject = JsonObject(emptyMap()),
        formatVersion: Long = CURRENT_VERSION,
    ): ByteArray {
        val root =
            buildJsonObject {
                extra.forEach { (k, v) -> if (k !in KNOWN_TOP) put(k, v) }
                put("formatVersion", JsonPrimitive(maxOf(formatVersion, CURRENT_VERSION)))
                put(
                    "rules",
                    kotlinx.serialization.json.JsonArray(
                        rules.map { r ->
                            buildJsonObject {
                                r.extra.forEach { (k, v) -> if (k !in KNOWN_ENTRY) put(k, v) }
                                put("rule", r.rule)
                                put("hitCount", JsonPrimitive(r.hitCount))
                                r.lastHitAtMilliseconds?.let { put("lastHitAtMilliseconds", JsonPrimitive(it)) }
                                r.lastError?.let { put("lastError", it) }
                            }
                        },
                    ),
                )
            }
        return Json.encodeToString(JsonElement.serializer(), root).encodeToByteArray()
    }

    /** The file's `formatVersion`, or null when the bytes are not a JSON object with an integer `formatVersion`. */
    fun peekVersion(bytes: ByteArray): Long? =
        try {
            ((Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject)?.get("formatVersion") as? JsonPrimitive)
                ?.takeIf { !it.isString }
                ?.longOrNull
        } catch (e: IllegalArgumentException) {
            null
        }

    /** Throws [IllegalArgumentException] (or a serialization exception) when the bytes are not a readable file. */
    fun decode(bytes: ByteArray): DecodedStorage {
        val root =
            Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject
                ?: throw IllegalArgumentException("storage root is not an object")
        val version =
            (root["formatVersion"] as? JsonPrimitive)?.longOrNull
                ?: throw IllegalArgumentException("missing formatVersion")
        val entries =
            root["rules"] as? kotlinx.serialization.json.JsonArray
                ?: throw IllegalArgumentException("missing rules")
        val rules =
            entries.map { e ->
                val o = e as? JsonObject ?: throw IllegalArgumentException("rule entry is not an object")
                val rule = o["rule"] as? JsonObject ?: throw IllegalArgumentException("entry has no rule")
                val id = (rule["id"] as? JsonPrimitive)?.contentOrNull ?: throw IllegalArgumentException("rule has no id")
                if (id.isEmpty()) throw IllegalArgumentException("rule has empty id")
                StoredRule(
                    rule = rule,
                    hitCount = (o["hitCount"] as? JsonPrimitive)?.longOrNull ?: 0L,
                    lastHitAtMilliseconds = (o["lastHitAtMilliseconds"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.longOrNull,
                    lastError = o["lastError"] as? JsonObject,
                    extra = JsonObject(o.filterKeys { it !in KNOWN_ENTRY }),
                )
            }
        return DecodedStorage(version, rules, JsonObject(root.filterKeys { it !in KNOWN_TOP }))
    }
}
