package io.github.citytexi.necto.networkinterceptor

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
