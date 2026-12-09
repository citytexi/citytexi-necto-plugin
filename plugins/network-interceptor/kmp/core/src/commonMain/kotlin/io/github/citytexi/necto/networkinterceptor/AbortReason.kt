package io.github.citytexi.necto.networkinterceptor

/** Why the core ended a call; only the core creates these. */
public class AbortReason internal constructor(
    public val message: String,
)
