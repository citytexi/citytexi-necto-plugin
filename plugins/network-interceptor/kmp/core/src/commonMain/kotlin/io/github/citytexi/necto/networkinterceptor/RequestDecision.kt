package io.github.citytexi.necto.networkinterceptor

public sealed interface RequestDecision : RequestStep {
    public class Proceed internal constructor(
        public val head: RequestHead,
        public val body: BodyChoice,
    ) : RequestDecision

    public class Respond internal constructor(
        public val status: Int,
        public val headers: List<Header>,
        public val bytes: ByteArray?,
    ) : RequestDecision

    public class Fail internal constructor(
        public val reason: AbortReason,
    ) : RequestDecision
}
