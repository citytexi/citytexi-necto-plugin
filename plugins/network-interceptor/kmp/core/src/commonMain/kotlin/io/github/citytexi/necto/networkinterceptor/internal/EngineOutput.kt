package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.CallReporter
import io.github.citytexi.necto.networkinterceptor.InterceptorLogger

/** Where the engine sends what it observed: the app's call reporter, if any, and the logger. */
internal class EngineOutput(
    val reporter: CallReporter?,
    val logger: InterceptorLogger,
)
