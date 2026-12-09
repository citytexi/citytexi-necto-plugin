package io.github.citytexi.necto.networkinterceptor.internal

/**
 * One step of contract section 6's apply order. A stage that needs the body returns [StageResult.NeedBody]
 * before it changes anything, and is run again once the body is there. New action types (delay, fault
 * injection) are added as new stages in the lists, without changing the existing stages.
 */
internal interface Stage {
    suspend fun run(call: CallState): StageResult
}
