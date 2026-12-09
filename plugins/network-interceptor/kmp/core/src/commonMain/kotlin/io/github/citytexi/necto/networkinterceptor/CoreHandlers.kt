package io.github.citytexi.necto.networkinterceptor

import io.github.citytexi.necto.networkinterceptor.internal.BreakpointQueue
import io.github.citytexi.necto.networkinterceptor.internal.RuleStore
import io.github.citytexi.necto.networkinterceptor.internal.Validator
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Bridge handlers (contract section 3). `rules.*` calls wait for the stored rules to load first;
 * `intercepts.*` go to the breakpoint queue (contract section 7).
 * Lives in the public package because [InterceptorHandlers] is sealed (same package required).
 */
internal class CoreHandlers(
    private val store: RuleStore,
    private val queue: BreakpointQueue,
    private val awaitLoaded: suspend () -> Unit,
) : InterceptorHandlers {
    override suspend fun rulesList(input: JsonElement): JsonElement {
        asObject(input)
        awaitLoaded()
        return JsonObject(mapOf("rules" to JsonArray(store.snapshot().map { it.toOutput() })))
    }

    override suspend fun rulesSet(input: JsonElement): JsonElement {
        val obj = asObject(input)
        Validator.checkRulesSet(obj)
        val rule = obj["rule"] as JsonObject
        val id = (rule["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (id == null || id.isEmpty() || id.length > MAX_RULE_ID_LENGTH) {
            throw InvalidInputException("rule.id must be a string of 1 to 128 characters")
        }
        val remaining =
            rule["remaining"]?.let { r ->
                (r as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull?.takeIf { it >= 0 }
                    ?: throw InvalidInputException("rule.remaining must be an integer of 0 or more")
            }
        val enabled =
            (rule["enabled"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
                ?: throw InvalidInputException("rule.enabled must be a boolean")
        if (enabled && remaining == 0L) {
            throw InvalidInputException("an enabled rule cannot have remaining 0: send remaining of 1 or more, or omit it")
        }
        val index =
            obj["index"]?.let { i ->
                (i as? JsonPrimitive)
                    ?.takeIf { !it.isString }
                    ?.longOrNull
                    ?.takeIf { it in 0..Int.MAX_VALUE }
                    ?.toInt()
                    ?: throw InvalidInputException("index must be an integer of 0 or more")
            }
        awaitLoaded()
        val stored = store.set(rule, index)
        return JsonObject(mapOf("rule" to stored.toOutput()))
    }

    override suspend fun rulesRemove(input: JsonElement): JsonElement {
        val obj = asObject(input)
        val id =
            (obj["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?: throw InvalidInputException("id must be a string")
        awaitLoaded()
        return JsonObject(mapOf("removed" to JsonPrimitive(store.remove(id))))
    }

    override fun interceptsObserve(input: JsonElement): Flow<JsonElement> {
        asObject(input)
        return queue.observe()
    }

    override suspend fun interceptsResume(input: JsonElement): JsonElement = queue.resume(asObject(input))

    private fun asObject(input: JsonElement): JsonObject =
        input as? JsonObject ?: throw InvalidInputException("input must be a JSON object")

    private companion object {
        const val MAX_RULE_ID_LENGTH = 128
    }
}
