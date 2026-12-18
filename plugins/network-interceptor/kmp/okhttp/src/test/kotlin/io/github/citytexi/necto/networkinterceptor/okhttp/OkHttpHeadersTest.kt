package io.github.citytexi.necto.networkinterceptor.okhttp

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import kotlin.test.Test
import kotlin.test.assertEquals

class OkHttpHeadersTest {
    private fun request(
        body: RequestBody?,
        vararg headers: Pair<String, String>,
    ): Request {
        val builder = Request.Builder().url("https://example.com/")
        headers.forEach { (name, value) -> builder.addHeader(name, value) }
        return builder.method(if (body == null) "GET" else "POST", body).build()
    }

    private fun Request.coreHeaders(): List<Pair<String, String>> = OkHttpHeaders.requestHeaders(this).map { it.name to it.value }

    @Test fun bodyTypeAddedWhenNoHeader() {
        val headers = request("x".toRequestBody("text/plain".toMediaType()), "X-A" to "1").coreHeaders()
        assertEquals(listOf("X-A" to "1", "Content-Type" to "text/plain; charset=utf-8"), headers)
    }

    @Test fun bodyTypeReplacesDifferentHeader() {
        // OkHttp's BridgeInterceptor sends the body's media type and drops every Content-Type header the app set.
        val headers =
            request(
                "x".toRequestBody("text/plain".toMediaType()),
                "Content-Type" to "application/json",
                "X-A" to "1",
                "content-type" to "application/xml",
            ).coreHeaders()
        assertEquals(listOf("X-A" to "1", "Content-Type" to "text/plain; charset=utf-8"), headers)
    }

    @Test fun headerKeptWhenBodyHasNoType() {
        val headers = request("x".toRequestBody(null), "Content-Type" to "application/json").coreHeaders()
        assertEquals(listOf("Content-Type" to "application/json"), headers)
    }

    @Test fun headerKeptWithoutBody() {
        val headers = request(null, "Content-Type" to "application/json").coreHeaders()
        assertEquals(listOf("Content-Type" to "application/json"), headers)
    }
}
