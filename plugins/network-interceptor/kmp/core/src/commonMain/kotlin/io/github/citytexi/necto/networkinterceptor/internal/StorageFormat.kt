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
        runCatchingNonFatal {
            ((Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject)?.get("formatVersion") as? JsonPrimitive)
                ?.takeIf { !it.isString }
                ?.longOrNull
        }.getOrElse { e -> if (e is IllegalArgumentException) null else throw e }

    /** Throws [IllegalArgumentException] (or a serialization exception) when the bytes are not a readable file. */
    fun decode(bytes: ByteArray): DecodedStorage {
        val root =
            requireNotNull(Json.parseToJsonElement(bytes.decodeToString()) as? JsonObject) { "storage root is not an object" }
        val version = requireNotNull((root["formatVersion"] as? JsonPrimitive)?.longOrNull) { "missing formatVersion" }
        val entries = requireNotNull(root["rules"] as? kotlinx.serialization.json.JsonArray) { "missing rules" }
        val rules =
            entries.map { e ->
                val o = requireNotNull(e as? JsonObject) { "rule entry is not an object" }
                val rule = requireNotNull(o["rule"] as? JsonObject) { "entry has no rule" }
                val id = requireNotNull((rule["id"] as? JsonPrimitive)?.contentOrNull) { "rule has no id" }
                require(id.isNotEmpty()) { "rule has empty id" }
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
