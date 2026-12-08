package io.github.citytexi.necto.networkinterceptor

public class Header(public val name: String, public val value: String)

public class RequestHead(
    public val method: String,
    public val url: String,
    public val headers: List<Header>,
    public val body: BodyPresence,
)

public class ResponseHead(
    public val status: Int,
    public val headers: List<Header>,
    public val body: BodyPresence,
)

public enum class BodyPresence { NONE, READABLE, STREAMING, NOT_READABLE }

public class CapturedBody(
    public val bytes: ByteArray,
    public val byteCount: Long,
    public val isTruncated: Boolean,
)

public sealed interface RequestStep {
    public data object NeedBody : RequestStep
}

public sealed interface ResponseStep {
    public data object NeedBody : ResponseStep
}

public sealed interface RequestDecision : RequestStep {
    public class Proceed(public val head: RequestHead, public val body: BodyChoice) : RequestDecision
    public class Respond(
        public val status: Int,
        public val headers: List<Header>,
        public val bytes: ByteArray?,
    ) : RequestDecision
    public class Fail(public val reason: AbortReason) : RequestDecision
}

public sealed interface ResponseDecision : ResponseStep {
    public class Deliver(public val head: ResponseHead, public val body: BodyChoice) : ResponseDecision
    public class Fail(public val reason: AbortReason) : ResponseDecision
}

public sealed interface BodyChoice {
    public data object Unchanged : BodyChoice
    public class Replaced(public val bytes: ByteArray) : BodyChoice
    public data object None : BodyChoice
}

public enum class CallOutcome { COMPLETED, FAILED, CANCELLED }

public class AbortReason(public val message: String)
