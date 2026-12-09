package io.github.citytexi.necto.networkinterceptor.ktor

import io.ktor.http.Headers

/** The status, headers and body of a response answered without the server (`mock`). */
internal class MockResponseParts(
    val status: Int,
    val headers: Headers,
    val body: ByteArray,
)
