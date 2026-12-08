package io.github.citytexi.necto.networkinterceptor.ktor

// Foundation has no public gzip decoder, and URLSession (the Darwin engine) already decodes gzip and deflate
// itself while keeping the Content-Encoding header, so decoding here again would be wrong. Encoded responses are
// reported as not readable.
internal actual fun supportsContentEncoding(encoding: String): Boolean = false

internal actual fun decodeContent(
    encoding: String,
    bytes: ByteArray,
): ByteArray? = null
