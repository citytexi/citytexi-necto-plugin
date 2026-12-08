package io.github.citytexi.necto.networkinterceptor.ktor

import io.ktor.client.request.HttpRequestBuilder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Defense in depth for contract section 9: a URL Ktor cannot parse fails the call with an IOException subtype. */
class ApplyUrlTest {
    @Test
    fun unparsableUrlFailsWithAbortedException() {
        for (url in listOf("http://host:abc/", "http://host:99999/")) {
            val e = assertFailsWith<NetworkInterceptorAbortedException> { applyUrl(HttpRequestBuilder(), url) }
            assertTrue(e.message!!.startsWith("network-interceptor"), e.message)
            assertTrue(e.cause is IllegalArgumentException || e.cause is IllegalStateException, "cause ${e.cause}")
        }
    }

    @Test
    fun parsableUrlIsApplied() {
        val request = HttpRequestBuilder()
        applyUrl(request, "https://api.example.com:8443/a?b=1")
        assertEquals("https://api.example.com:8443/a?b=1", request.url.buildString())
    }
}
