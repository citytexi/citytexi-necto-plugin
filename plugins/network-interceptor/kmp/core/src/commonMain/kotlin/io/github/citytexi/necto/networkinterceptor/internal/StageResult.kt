package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.AbortReason
import io.github.citytexi.necto.networkinterceptor.RequestDecision

internal sealed interface StageResult {
    object Next : StageResult

    /** Skip the remaining stages of this phase and go on with the current values. */
    object SkipRest : StageResult

    object NeedBody : StageResult

    class Respond(
        val decision: RequestDecision.Respond,
    ) : StageResult

    class Fail(
        val reason: AbortReason,
    ) : StageResult
}
