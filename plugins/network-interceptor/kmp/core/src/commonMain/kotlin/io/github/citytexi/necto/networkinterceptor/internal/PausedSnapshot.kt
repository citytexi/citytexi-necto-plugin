package io.github.citytexi.necto.networkinterceptor.internal

/** What the validator needs to know about a paused intercept (contract section 7). */
internal class PausedSnapshot(
    val target: String,
    val requestBodyEditable: Boolean,
    val responseBodyEditable: Boolean,
)
