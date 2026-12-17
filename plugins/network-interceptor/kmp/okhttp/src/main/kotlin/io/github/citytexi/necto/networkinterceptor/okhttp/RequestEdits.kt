package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.BodyChoice
import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import io.github.citytexi.necto.networkinterceptor.RequestHead
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/** Builds the request to send from the core's `proceed` decision (contract section 8). */
internal object RequestEdits {
    /**
     * [request] with the method, URL and headers of [head] and the body [choice] picks. Throws
     * [NetworkInterceptorAbortedException] when OkHttp cannot use the result (a URL it does not parse, a body on `GET`).
     */
    fun apply(
        request: Request,
        head: RequestHead,
        choice: BodyChoice,
        logger: InterceptorLogger,
    ): Request {
        val url = head.url.toHttpUrlOrNull() ?: throw Aborts.unusableUrl(head.url)
        val contentType = OkHttpHeaders.contentType(head.headers)
        val mediaType = contentType?.toMediaTypeOrNull()
        if (contentType != null && mediaType == null) {
            // Passes the core's header check but is not a media type OkHttp parses ("json"). Sent as given: OkHttp
            // keeps a Content-Type header when the body has no media type.
            logger.log(
                InterceptorLogger.Level.WARN,
                "network-interceptor: Content-Type \"$contentType\" is not a media type OkHttp can parse; sending it as given",
            )
        }
        val body =
            when (choice) {
                BodyChoice.Unchanged -> request.body?.let { unchangedBody(it, mediaType) }
                is BodyChoice.Replaced -> choice.bytes.toRequestBody(mediaType)
                BodyChoice.None -> null
            }
        // OkHttp sets Content-Length from the body.
        val headers = head.headers.filterNot { it.name.equals(OkHttpHeaders.CONTENT_LENGTH, ignoreCase = true) }
        return try {
            request
                .newBuilder()
                .url(url)
                .headers(OkHttpHeaders.toOkHttp(headers))
                .method(head.method, RequestBodies.bodyForMethod(head.method, body))
                .build()
        } catch (e: IllegalArgumentException) {
            throw Aborts.refused(e)
        }
    }

    /** The original body, with the media type of the decided `Content-Type` when that differs from the body's own. */
    private fun unchangedBody(
        body: RequestBody,
        mediaType: MediaType?,
    ): RequestBody = if (body.contentType()?.toString() == mediaType?.toString()) body else RequestBodies.withMediaType(body, mediaType)
}
