package io.github.citytexi.necto.networkinterceptor.internal

import kotlinx.serialization.json.JsonObject

/** What a `paused` event shows of a paused call (contract section 7): the rule, the side, and the paused values. */
internal class PausedIntercept(
    val ruleId: String,
    val target: String,
    val request: JsonObject,
    val response: JsonObject?,
)
