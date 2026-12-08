package io.github.citytexi.necto.networkinterceptor.ktor

// Decoders come with the OkHttp engine support.
internal actual fun supportsContentEncoding(encoding: String): Boolean = false

internal actual fun decodeContent(encoding: String, bytes: ByteArray): ByteArray? = null
