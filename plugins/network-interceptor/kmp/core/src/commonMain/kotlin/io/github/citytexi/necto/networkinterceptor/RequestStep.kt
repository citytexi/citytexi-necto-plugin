package io.github.citytexi.necto.networkinterceptor

public sealed interface RequestStep {
    public data object NeedBody : RequestStep
}
