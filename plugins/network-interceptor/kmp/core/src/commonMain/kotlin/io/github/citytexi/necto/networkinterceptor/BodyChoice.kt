package io.github.citytexi.necto.networkinterceptor

public sealed interface BodyChoice {
    public data object Unchanged : BodyChoice

    public class Replaced internal constructor(
        public val bytes: ByteArray,
    ) : BodyChoice

    public data object None : BodyChoice
}
