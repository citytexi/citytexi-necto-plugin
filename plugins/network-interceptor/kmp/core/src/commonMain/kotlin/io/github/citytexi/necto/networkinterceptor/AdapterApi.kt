package io.github.citytexi.necto.networkinterceptor

/*
 * Adapter functions (contract section 8). How these types evolve without breaking adapters compiled against an
 * older core:
 * - Values an adapter builds ([Header], [RequestHead], [ResponseHead], [CapturedBody]) have a private constructor and
 *   are made with their builder: the `Header { ... }` style function in Kotlin, or `Builder().build()` from Java and
 *   Swift. A field added later is a new builder property with a default, so no existing constructor, method or
 *   synthetic signature changes. Fields that exist now never become optional-with-a-different-meaning.
 * - Values only the core builds (the decisions, [BodyChoice.Replaced], [AbortReason]) have internal constructors:
 *   adapters only read them, so a field added later is just a new getter.
 * - None of them is a data class: `componentN` and `copy` would change with every added field.
 */

/** One header line. Names keep the case the app or server used. */
public class Header private constructor(
    builder: Builder,
) {
    public val name: String = checkNotNull(builder.name) { "Header.name is required" }
    public val value: String = checkNotNull(builder.value) { "Header.value is required" }

    /** A builder that starts from this header's values. */
    public fun toBuilder(): Builder = Builder(this)

    public class Builder() {
        /** Starts from the values of [header]. */
        public constructor(header: Header) : this() {
            name = header.name
            value = header.value
        }

        /** Required. */
        public var name: String? = null

        /** Required. */
        public var value: String? = null

        /** Throws [IllegalStateException] when a required field is not set. */
        public fun build(): Header = Header(this)
    }
}

/** Builds a [Header]; [Header.Builder.name] and [Header.Builder.value] are required. */
public fun Header(block: Header.Builder.() -> Unit): Header = Header.Builder().apply(block).build()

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

/** Builds a [RequestHead]; method, url and body are required, headers default to none. */
public fun RequestHead(block: RequestHead.Builder.() -> Unit): RequestHead = RequestHead.Builder().apply(block).build()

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

/** Builds a [ResponseHead]; status and body are required, headers default to none. */
public fun ResponseHead(block: ResponseHead.Builder.() -> Unit): ResponseHead = ResponseHead.Builder().apply(block).build()

public enum class BodyPresence { NONE, READABLE, STREAMING, NOT_READABLE }

/** A body the adapter read: all of it, or a prefix when [isTruncated]. */
public class CapturedBody private constructor(
    builder: Builder,
) {
    public val bytes: ByteArray = checkNotNull(builder.bytes) { "CapturedBody.bytes is required" }

    /** The size of the whole body in bytes, which is more than `bytes.size` when [isTruncated]. */
    public val byteCount: Long = builder.byteCount ?: bytes.size.toLong()
    public val isTruncated: Boolean = builder.isTruncated

    /** A builder that starts from this body's values. */
    public fun toBuilder(): Builder = Builder(this)

    public class Builder() {
        /** Starts from the values of [body]. */
        public constructor(body: CapturedBody) : this() {
            bytes = body.bytes
            byteCount = body.byteCount
            isTruncated = body.isTruncated
        }

        /** Required. */
        public var bytes: ByteArray? = null

        /** Null (the default) means `bytes.size`. */
        public var byteCount: Long? = null

        /** Defaults to false. */
        public var isTruncated: Boolean = false

        /** Throws [IllegalStateException] when a required field is not set. */
        public fun build(): CapturedBody = CapturedBody(this)
    }
}

/** Builds a [CapturedBody]; bytes is required, byteCount defaults to `bytes.size`, isTruncated to false. */
public fun CapturedBody(block: CapturedBody.Builder.() -> Unit): CapturedBody = CapturedBody.Builder().apply(block).build()

public sealed interface RequestStep {
    public data object NeedBody : RequestStep
}

public sealed interface ResponseStep {
    public data object NeedBody : ResponseStep
}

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

public sealed interface ResponseDecision : ResponseStep {
    public class Deliver internal constructor(
        public val head: ResponseHead,
        public val body: BodyChoice,
    ) : ResponseDecision

    public class Fail internal constructor(
        public val reason: AbortReason,
    ) : ResponseDecision
}

public sealed interface BodyChoice {
    public data object Unchanged : BodyChoice

    public class Replaced internal constructor(
        public val bytes: ByteArray,
    ) : BodyChoice

    public data object None : BodyChoice
}

public enum class CallOutcome { COMPLETED, FAILED, CANCELLED }

/** Why the core ended a call; only the core creates these. */
public class AbortReason internal constructor(
    public val message: String,
)
