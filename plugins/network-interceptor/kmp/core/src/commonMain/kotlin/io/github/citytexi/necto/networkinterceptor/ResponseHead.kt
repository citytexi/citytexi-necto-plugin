package io.github.citytexi.necto.networkinterceptor

/** The final response the adapter received, or the mock response after [RequestDecision.Respond]. */
public class ResponseHead private constructor(
    builder: Builder,
) {
    public val status: Int = checkNotNull(builder.status) { "ResponseHead.status is required" }
    public val headers: List<Header> = builder.headers
    public val body: BodyPresence = checkNotNull(builder.body) { "ResponseHead.body is required" }

    /** A builder that starts from this head's values. */
    public fun toBuilder(): Builder = Builder(this)

    public class Builder() {
        /** Starts from the values of [head]. */
        public constructor(head: ResponseHead) : this() {
            status = head.status
            headers = head.headers
            body = head.body
        }

        /** Required. */
        public var status: Int? = null

        /** Defaults to no headers. */
        public var headers: List<Header> = emptyList()

        /** Required, so a body is never reported absent by omission. */
        public var body: BodyPresence? = null

        /** Throws [IllegalStateException] when a required field is not set. */
        public fun build(): ResponseHead = ResponseHead(this)
    }
}
