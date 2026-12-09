package io.github.citytexi.necto.networkinterceptor

internal expect fun currentEpochMilliseconds(): Long

/** Builds a [NetworkInterceptorConfig]: options not set in [block] keep their defaults. */
public fun NetworkInterceptorConfig(block: NetworkInterceptorConfig.Builder.() -> Unit): NetworkInterceptorConfig =
    NetworkInterceptorConfig.Builder().apply(block).build()
