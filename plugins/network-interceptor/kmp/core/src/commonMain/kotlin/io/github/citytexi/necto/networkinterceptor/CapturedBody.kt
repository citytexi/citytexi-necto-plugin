package io.github.citytexi.necto.networkinterceptor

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
