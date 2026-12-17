package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.Header
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/** Responses made without the server (contract section 8 `respond`). */
internal object MockResponses {
    fun build(
        request: Request,
        status: Int,
        headers: List<Header>,
        bytes: ByteArray,
    ): Response {
        val now = System.currentTimeMillis()
        return Response
            .Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(status)
            .message("")
            .headers(OkHttpHeaders.toOkHttp(headers))
            .body(bytes.toResponseBody(OkHttpHeaders.mediaType(headers)))
            .sentRequestAtMillis(now)
            .receivedResponseAtMillis(now)
            .build()
    }
}
