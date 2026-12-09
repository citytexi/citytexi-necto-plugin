package io.github.citytexi.necto.networkinterceptor.internal

internal sealed interface OperationResult {
    class Applied(
        val message: Message,
    ) : OperationResult

    class Failed(
        val reason: String,
        val message: String,
    ) : OperationResult
}
