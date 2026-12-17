package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.Header
import okhttp3.Headers
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request

/** Header conversion between OkHttp and the core. */
internal object OkHttpHeaders {
    const val CONTENT_TYPE = "Content-Type"
    const val CONTENT_LENGTH = "Content-Length"
    const val CONTENT_ENCODING = "Content-Encoding"

    fun toCore(headers: Headers): List<Header> = headers.map { (name, value) -> header(name, value) }

    /**
     * The headers OkHttp sends for [request]. When the body has a media type, OkHttp's `BridgeInterceptor` drops every
     * `Content-Type` header the app set and adds the body's type last (OkHttp 4 and 5 alike), so the core sees the same.
     */
    fun requestHeaders(request: Request): List<Header> {
        val headers = toCore(request.headers)
        val contentType = request.body?.contentType() ?: return headers
        return headers.filterNot { it.name.equals(CONTENT_TYPE, ignoreCase = true) } + header(CONTENT_TYPE, contentType.toString())
    }

    /**
     * OkHttp headers in the same order. Values are added without OkHttp's ASCII check: the core checks every value
     * the panel sends (contract section 4), and a value the app set itself was already accepted by OkHttp.
     */
    fun toOkHttp(headers: List<Header>): Headers {
        val builder = Headers.Builder()
        headers.forEach { builder.addUnsafeNonAscii(it.name, it.value) }
        return builder.build()
    }

    /** [headers] for a replaced body of [size] bytes: no `Content-Encoding`, `Content-Length` set to [size]. */
    fun replacedHeaders(
        headers: List<Header>,
        size: Int,
    ): List<Header> =
        headers.filterNot {
            it.name.equals(CONTENT_ENCODING, ignoreCase = true) || it.name.equals(CONTENT_LENGTH, ignoreCase = true)
        } + header(CONTENT_LENGTH, size.toString())

    /** The last `Content-Type` value in [headers], or `null`. */
    fun contentType(headers: List<Header>): String? = headers.lastOrNull { it.name.equals(CONTENT_TYPE, ignoreCase = true) }?.value

    fun mediaType(headers: List<Header>): MediaType? = contentType(headers)?.toMediaTypeOrNull()

    fun header(
        name: String,
        value: String,
    ): Header =
        Header {
            this.name = name
            this.value = value
        }
}
