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
    return if (wantedMethod != null && wantedMethod != method) false else urlMatches(match["url"]?.jsonObject, normalizedUrl)
}

/** [url] is the `match.url` object, or null when the rule has none. */
private fun urlMatches(
    url: JsonObject?,
    normalizedUrl: String,
): Boolean {
    if (url == null) return false
    val type = url["type"]?.jsonPrimitive?.content
    val value = url["value"]?.jsonPrimitive?.content
    return when {
        value == null -> false
        type == "exact" -> value == normalizedUrl
        type == "glob" -> Glob.matches(value, normalizedUrl)
        else -> false
    }
}
