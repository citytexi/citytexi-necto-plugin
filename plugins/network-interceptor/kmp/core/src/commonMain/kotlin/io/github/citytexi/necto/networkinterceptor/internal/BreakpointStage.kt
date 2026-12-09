package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.AbortReason
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Steps 2 and 5: pause at the first matching breakpoint rule that gets a reservation (contract section 7).
 * [lock] is the engine's lock, which guards the call's `ended` and `activePause`.
 */
internal class BreakpointStage(
    private val target: Target,
    private val gate: Gate,
    private val store: RuleStore,
    private val queue: BreakpointQueue,
    private val reports: CallReports,
    private val lock: SynchronizedObject,
) : Stage {
    override suspend fun run(call: CallState): StageResult {
        val rules = RuleActions.of(call, "breakpoint", target)
        return notReady(call, rules) ?: reserveFirst(call, rules)?.let { pause(call, it) } ?: StageResult.Next
    }

    /** What this stage returns before it reserves anything, or null when it may pause. */
    private suspend fun notReady(
        call: CallState,
        rules: List<StoredRule>,
    ): StageResult? =
        when {
            rules.isEmpty() -> StageResult.Next
            // No subscriber: the breakpoint passes without reserving (contract section 2, 6).
            !gate.awaitSubscriberForStartup() -> StageResult.Next
            call.side(target).needsCapture -> StageResult.NeedBody
            else -> null
        }

    /** The first rule that gets a reservation, with its hit taken, or null when none does. */
    private fun reserveFirst(
        call: CallState,
        rules: List<StoredRule>,
    ): StoredRule? =
        rules.firstOrNull { rule ->
            val reservation = store.reserve(rule.id)
            if (reservation != null) {
                // Every way a pause ends counts as a hit, so the hit is taken as the pause starts.
                store.consume(reservation)
                reports.markHit(call)
            }
            reservation != null
        }

    private suspend fun pause(
        call: CallState,
        rule: StoredRule,
    ): StageResult {
        val requestJson = CallJson.request(call)
        val responseJson = if (target == Target.RESPONSE) CallJson.response(call.side(Target.RESPONSE)) else null
        val snapshot =
            PausedSnapshot(
                target = target.wire,
                requestBodyEditable = call.request.bodyEditable,
                responseBodyEditable = call.response?.bodyEditable ?: false,
            )
        val result =
            coroutineScope {
                val pending =
                    async(start = CoroutineStart.UNDISPATCHED) {
                        queue.pause(rule.id, target.wire, requestJson, responseJson, snapshot)
                    }
                val endedAlready =
                    synchronized(lock) {
                        call.activePause = pending
                        call.ended
                    }
                if (endedAlready) pending.cancel()
                try {
                    runCatching { pending.await() }.getOrElse { e ->
                        if (e !is CancellationException) throw e
                        // Our own caller cancelled: rethrow. Otherwise endCall(CANCELLED) ended the pause.
                        // coroutineScope would rethrow it too; ensureActive keeps that meaning here instead of relying on the scope.
                        currentCoroutineContext().ensureActive()
                        null
                    }
                } finally {
                    synchronized(lock) { call.activePause = null }
                }
            } ?: return StageResult.Fail(AbortReason("network-interceptor: the call was cancelled while paused at a breakpoint"))
        return when (result) {
            is PauseResult.Continue -> {
                result.requestEdit?.let { CallJson.applyRequestEdit(call, it) }
                result.responseEdit?.let { CallJson.applyResponseEdit(call.side(Target.RESPONSE), it) }
                StageResult.Next
            }
            PauseResult.Abort -> StageResult.Fail(AbortReason("network-interceptor aborted the call at breakpoint rule ${rule.id}"))
            // Contract section 2: no rule applies once Necto is gone, so the later stages (mock) are skipped.
            // What applied while connected stays. A `timeout` ending happened while connected: go on.
            is PauseResult.Original ->
                if (result.reason == BreakpointQueue.DISCONNECTED) StageResult.SkipRest else StageResult.Next
        }
    }
}
