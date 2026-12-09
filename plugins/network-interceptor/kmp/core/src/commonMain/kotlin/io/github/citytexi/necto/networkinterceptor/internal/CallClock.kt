package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.Clock
import kotlin.time.TimeSource

/** The wall clock for a call's start time and the monotonic time source for its duration. */
internal class CallClock(
    val wallClock: Clock,
    val timeSource: TimeSource,
)
