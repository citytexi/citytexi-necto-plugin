package io.github.citytexi.necto.networkinterceptor.internal

internal sealed interface BodyState {
    object Absent : BodyState

    class Bytes(
        val bytes: ByteArray,
        val isTruncated: Boolean,
    ) : BodyState

    object Streaming : BodyState

    object NotReadable : BodyState

    /** Body exists and is readable but was not buffered. Content operations on it are an engine bug. */
    object NotCaptured : BodyState
}
