package io.github.citytexi.necto.networkinterceptor.ktor

import io.github.citytexi.necto.networkinterceptor.Header
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders

/** Header conversion between Ktor and the core, shared by the request and the response stage of a call. */
internal object KtorHeaders {
    /** A response with this content type is a stream (contract section 4 `streamingBody`). */
    val EVENT_STREAM = ContentType("text", "event-stream")

    /** Request headers Ktor takes from the body content, not from the request headers. */
    val CONTENT_HEADERS =
        setOf(HttpHeaders.ContentType, HttpHeaders.ContentLength, HttpHeaders.TransferEncoding, HttpHeaders.Upgrade)
            .map { it.lowercase() }
            .toSet()

    fun flatten(headers: Headers): List<Header> {
        val list = ArrayList<Header>()
        headers.entries().forEach { (name, values) -> values.forEach { list += header(name, it) } }
        return list
    }

    fun header(
        name: String,
        value: String,
    ): Header =
        Header {
            this.name = name
            this.value = value
        }

    fun toHeaders(headers: List<Header>): Headers = Headers.build { headers.forEach { append(it.name, it.value) } }

    /** Contract section 4: a replaced body drops `Content-Encoding` and gets a matching `Content-Length`. */
    fun replacedHeaders(
        headers: List<Header>,
        size: Int,
    ): List<Header> =
        headers.filterNot {
            it.name.equals(HttpHeaders.ContentEncoding, ignoreCase = true) ||
                it.name.equals(HttpHeaders.ContentLength, ignoreCase = true)
        } + header(HttpHeaders.ContentLength, size.toString())

    fun parseContentType(value: String): ContentType? = runCatchingNonFatal { ContentType.parse(value) }.getOrNull()
}
