package io.github.citytexi.necto.networkinterceptor.internal

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** [match] is the rule's `match` object (contract section 5); [normalizedUrl] is in URL normal form. */
internal fun ruleMatches(
    match: JsonObject,
    method: String,
    normalizedUrl: String,
): Boolean {
    val wantedMethod = match["method"]?.jsonPrimitive?.content
    if (wantedMethod != null && wantedMethod != method) return false
    val url = match["url"]?.jsonObject ?: return false
    val type = url["type"]?.jsonPrimitive?.content
    val value = url["value"]?.jsonPrimitive?.content ?: return false
    return when (type) {
        "exact" -> value == normalizedUrl
        "glob" -> Glob.matches(value, normalizedUrl)
        else -> false
    }
}
