package io.github.citytexi.necto.networkinterceptor

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonElement

/**
 * Entry points the platform registration calls with the JSON the Necto panel sends. Sealed so new contract
 * operations can be added without breaking implementers outside this module.
 */
public sealed interface InterceptorHandlers {
    public suspend fun rulesList(input: JsonElement): JsonElement

    public suspend fun rulesSet(input: JsonElement): JsonElement

    public suspend fun rulesRemove(input: JsonElement): JsonElement

    /** Throws [InvalidInputException] at once when [input] is not a JSON object. */
    public fun interceptsObserve(input: JsonElement): Flow<JsonElement>

    public suspend fun interceptsResume(input: JsonElement): JsonElement
}
