package io.github.citytexi.necto.networkinterceptor.ktor

import io.ktor.http.ContentType
import io.ktor.http.Headers

/** The content type and content-level headers a request body carries. */
internal class BodyMeta(
    val contentType: ContentType?,
    val headers: Headers,
)
