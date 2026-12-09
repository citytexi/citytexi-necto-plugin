package io.github.citytexi.necto.networkinterceptor.internal

import kotlinx.serialization.json.JsonArray

/** Steps 1 and 4: apply every matching modify rule in order, each atomically (contract sections 5, 6). */
internal class ModifyStage(
    private val target: Target,
    private val store: RuleStore,
    private val reports: CallReports,
) : Stage {
    override suspend fun run(call: CallState): StageResult {
        val rules = RuleActions.of(call, "modify", target)
        return when {
            rules.isEmpty() -> StageResult.Next
            // Ask for the body before applying anything, so a content operation never sees an unread body.
            needsBody(call.side(target), rules) -> StageResult.NeedBody
            else -> {
                val side = call.side(target)
                for (rule in rules) applyRule(call, side, rule)
                StageResult.Next
            }
        }
    }

    private fun needsBody(
        side: Side,
        rules: List<StoredRule>,
    ): Boolean = side.needsCapture && rules.any { operations(it)?.let(::needsBodyContent) ?: false }

    private fun applyRule(
        call: CallState,
        side: Side,
        rule: StoredRule,
    ) {
        val ops = operations(rule)
        if (ops == null) {
            store.recordError(rule.id, "unsupportedOperation", "modify action has no operations array")
            return
        }
        val reservation = store.reserve(rule.id) ?: return
        when (val result = applyOperations(side.message, ops)) {
            is OperationResult.Applied -> {
                side.message = result.message
                store.consume(reservation)
                reports.markHit(call)
            }
            is OperationResult.Failed -> {
                store.release(reservation)
                store.recordError(rule.id, result.reason, result.message)
            }
        }
    }

    private fun operations(rule: StoredRule): JsonArray? = RuleActions.action(rule)?.get("operations") as? JsonArray
}
