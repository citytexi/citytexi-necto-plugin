package io.github.citytexi.necto.networkinterceptor.internal

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** Reads a stored rule's `action` and decides which rules apply to a call (contract sections 5, 6). */
internal object RuleActions {
    fun action(rule: StoredRule): JsonObject? = rule.rule["action"] as? JsonObject

    fun type(rule: StoredRule): String? = (action(rule)?.get("type") as? JsonPrimitive)?.takeIf { it.isString }?.content

    fun target(rule: StoredRule): Target? =
        when ((action(rule)?.get("target") as? JsonPrimitive)?.content) {
            "request" -> Target.REQUEST
            "response" -> Target.RESPONSE
            else -> null
        }

    /** Action types this version applies. Anything else is skipped with `lastError` `unsupportedAction`. */
    fun isSupported(rule: StoredRule): Boolean =
        when (type(rule)) {
            "mock" -> true
            "modify", "breakpoint" -> target(rule) != null
            else -> false
        }

    fun of(
        call: CallState,
        actionType: String,
        actionTarget: Target?,
    ): List<StoredRule> = call.rules.filter { type(it) == actionType && (actionTarget == null || target(it) == actionTarget) }

    fun matching(
        rules: List<StoredRule>,
        call: CallState,
    ): List<StoredRule> =
        rules.filter { stored ->
            val rule = stored.rule
            if ((rule["enabled"] as? JsonPrimitive)?.booleanOrNull != true) return@filter false
            val match = rule["match"] as? JsonObject ?: return@filter false
            // A stored rule from another app version may be malformed: it simply does not match.
            runCatchingNonFatal { ruleMatches(match, call.original.method, call.normalizedUrl) }
                .getOrElse { e -> if (e is IllegalArgumentException) false else throw e }
        }
}
