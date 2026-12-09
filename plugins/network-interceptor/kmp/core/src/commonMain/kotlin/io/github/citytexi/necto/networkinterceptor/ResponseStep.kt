package io.github.citytexi.necto.networkinterceptor

public sealed interface ResponseStep {
    public data object NeedBody : ResponseStep
}
