package io.github.citytexi.necto.networkinterceptor.internal

import kotlin.time.TimeMark

/** When a breakpoint paused a call. */
internal class PauseTiming(
    /** Wall clock pause time, reported as `pausedAtMilliseconds`. */
    val atMilliseconds: Long,
    /** Monotonic pause time: remaining time is measured from it, never from the wall clock. */
    val mark: TimeMark,
    /** The gate's disconnect epoch at the pause: a later value means the connection dropped since. */
    val disconnectEpoch: Long,
)
