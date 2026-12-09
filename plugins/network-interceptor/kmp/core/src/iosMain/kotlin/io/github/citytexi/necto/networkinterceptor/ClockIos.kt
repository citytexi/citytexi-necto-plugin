package io.github.citytexi.necto.networkinterceptor

import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSince1970

internal actual fun currentEpochMilliseconds(): Long = (NSDate().timeIntervalSince1970 * MILLISECONDS_PER_SECOND).toLong()

private const val MILLISECONDS_PER_SECOND = 1000.0
