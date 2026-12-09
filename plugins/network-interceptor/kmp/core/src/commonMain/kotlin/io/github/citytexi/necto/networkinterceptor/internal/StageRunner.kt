package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.BodyChoice
import io.github.citytexi.necto.networkinterceptor.RequestDecision
import io.github.citytexi.necto.networkinterceptor.RequestStep
import io.github.citytexi.necto.networkinterceptor.ResponseDecision
import io.github.citytexi.necto.networkinterceptor.ResponseStep

/** Runs a phase's stages in order (contract section 6) and turns the first result that stops them into the adapter's step. */
internal class StageRunner(
    private val requestStages: List<Stage>,
    private val responseStages: List<Stage>,
    private val reports: CallReports,
) {
    suspend fun runRequest(
        call: CallState,
        from: Int,
    ): RequestStep {
        call.phase = CallState.Phase.REQUEST
        val stop = firstStop(requestStages, call, from)
        return when (val result = stop.value) {
            StageResult.Next, StageResult.SkipRest -> {
                finishRequest(call)
                RequestDecision.Proceed(CallHeads.request(call), call.request.bodyChoice())
            }
            StageResult.NeedBody -> {
                call.resumeAt = stop.index
                call.phase = CallState.Phase.REQUEST_BODY
                RequestStep.NeedBody
            }
            is StageResult.Respond -> {
                finishRequest(call)
                result.decision
            }
            is StageResult.Fail -> {
                call.failure = result.reason.message
                finishRequest(call)
                RequestDecision.Fail(result.reason)
            }
        }
    }

    suspend fun runResponse(
        call: CallState,
        from: Int,
    ): ResponseStep {
        call.phase = CallState.Phase.RESPONSE
        val stop = firstStop(responseStages, call, from)
        return when (val result = stop.value) {
            StageResult.Next, StageResult.SkipRest -> finishResponse(call)
            StageResult.NeedBody -> {
                call.resumeAt = stop.index
                call.phase = CallState.Phase.RESPONSE_BODY
                ResponseStep.NeedBody
            }
            is StageResult.Fail -> {
                call.failure = result.reason.message
                call.phase = CallState.Phase.DONE
                reports.reportStartedIfHit(call)
                ResponseDecision.Fail(result.reason)
            }
            is StageResult.Respond -> error("mock is a request stage")
        }
    }

    fun proceedWithoutRules(call: CallState): RequestDecision {
        call.phase = CallState.Phase.AFTER_REQUEST
        return RequestDecision.Proceed(call.original, BodyChoice.Unchanged)
    }

    fun finishResponse(call: CallState): ResponseDecision {
        call.phase = CallState.Phase.DONE
        reports.reportStartedIfHit(call)
        val side = call.side(Target.RESPONSE)
        return ResponseDecision.Deliver(CallHeads.response(call, side), side.bodyChoice())
    }

    private fun finishRequest(call: CallState) {
        call.phase = CallState.Phase.AFTER_REQUEST
        reports.reportStartedIfHit(call)
    }

    /** Runs [stages] from [from] until one returns something other than [StageResult.Next]; [StageResult.Next] when none does. */
    private suspend fun firstStop(
        stages: List<Stage>,
        call: CallState,
        from: Int,
    ): IndexedValue<StageResult> {
        for (i in from until stages.size) {
            val result = stages[i].run(call)
            if (result != StageResult.Next) return IndexedValue(i, result)
        }
        return IndexedValue(stages.size, StageResult.Next)
    }
}
