package io.github.citytexi.necto.networkinterceptor

public sealed interface ResponseDecision : ResponseStep {
    public class Deliver internal constructor(
        public val head: ResponseHead,
        public val body: BodyChoice,
    ) : ResponseDecision

    public class Fail internal constructor(
        public val reason: AbortReason,
    ) : ResponseDecision
}
