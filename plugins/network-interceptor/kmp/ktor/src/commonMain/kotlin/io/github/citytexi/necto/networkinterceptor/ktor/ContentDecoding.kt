package io.github.citytexi.necto.networkinterceptor.ktor

/**
 * Whether [decodeContent] can decode a response with `Content-Encoding: [encoding]` (the header value, trimmed).
 * Asked before the body is read, so a response the platform cannot decode is reported to the core as
 * `NOT_READABLE` (contract section 4 Body: the core sees decoded bytes).
 */
internal expect fun supportsContentEncoding(encoding: String): Boolean

/** [bytes] decoded from `Content-Encoding: [encoding]`, or `null` when the encoding is not supported or the bytes are invalid. */
internal expect fun decodeContent(
    encoding: String,
    bytes: ByteArray,
): ByteArray?
