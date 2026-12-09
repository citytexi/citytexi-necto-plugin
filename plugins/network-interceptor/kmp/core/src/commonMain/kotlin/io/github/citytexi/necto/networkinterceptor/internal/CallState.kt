package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.RequestHead
import io.github.citytexi.necto.networkinterceptor.ResponseHead
import io.github.citytexi.necto.networkinterceptor.normalizeUrl
import kotlinx.coroutines.Job
import kotlin.time.TimeMark

/** Per-call state, keyed by `callId`. Matching always uses [original] (contract section 6 "매칭은 원래 값으로"). */
internal class CallState(
    val callId: String,
    val original: RequestHead,
    val startedAtMilliseconds: Long,
    /** Monotonic start, for the duration: a wall clock change during the call must not move it. */
    val startMark: TimeMark,
) {
    val normalizedUrl: String = normalizeUrl(original.url)
    var method: String = original.method
    var url: String = original.url
    val request = Side(original.body, Message(null, original.headers, Side.initialBody(original.body)))
    var originalResponse: ResponseHead? = null
    var response: Side? = null
    var mockBytes: ByteArray? = null

    /** Matching, supported rules of the current phase, in list order. */
    var rules: List<StoredRule> = emptyList()

    /** Index of the stage to rerun after the adapter provides the body. */
    var resumeAt: Int = 0
    var phase: Phase = Phase.REQUEST
    var failure: String? = null

    // Guarded by the engine lock.
    var hit = false
    var startedReported = false
    var ended = false
    var activePause: Job? = null

    fun side(target: Target): Side =
        when (target) {
            Target.REQUEST -> request
            Target.RESPONSE -> response ?: error("response stage before receiveResponse")
        }

    enum class Phase { REQUEST, REQUEST_BODY, AFTER_REQUEST, RESPONSE, RESPONSE_BODY, DONE }
}
