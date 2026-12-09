package io.github.citytexi.necto.networkinterceptor

/** The request an adapter is about to send, as the app built it. */
public class RequestHead private constructor(
    builder: Builder,
) {
    public val method: String = checkNotNull(builder.method) { "RequestHead.method is required" }
    public val url: String = checkNotNull(builder.url) { "RequestHead.url is required" }
    public val headers: List<Header> = builder.headers
    public val body: BodyPresence = checkNotNull(builder.body) { "RequestHead.body is required" }

    /** A builder that starts from this head's values. */
    public fun toBuilder(): Builder = Builder(this)

    public class Builder() {
        /** Starts from the values of [head]. */
        public constructor(head: RequestHead) : this() {
            method = head.method
            url = head.url
            headers = head.headers
            body = head.body
        }

        /** Required. */
        public var method: String? = null

        /** Required: the normalized absolute URL. */
        public var url: String? = null

        /** Defaults to no headers. */
        public var headers: List<Header> = emptyList()

        /** Required, so a body is never reported absent by omission. */
        public var body: BodyPresence? = null

        /** Throws [IllegalStateException] when a required field is not set. */
        public fun build(): RequestHead = RequestHead(this)
    }
}
