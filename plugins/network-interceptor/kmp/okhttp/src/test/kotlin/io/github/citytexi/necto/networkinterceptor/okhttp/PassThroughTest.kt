package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorCore
import io.github.citytexi.necto.networkinterceptor.PASS_THROUGH_HEADER
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val MOCK = """{"status":201,"body":{"encoding":"utf8","data":"mocked"}}"""

class PassThroughTest {
    private lateinit var f: Fixture

    @BeforeTest fun setUp() {
        f = Fixture()
    }

    @AfterTest fun tearDown() = f.close()

    private fun get(vararg markers: Pair<String, String>): String {
        val request = Request.Builder().url(f.base)
        markers.forEach { (name, value) -> request.addHeader(name, value) }
        return f
            .client()
            .newCall(request.build())
            .execute()
            .use { it.body!!.string() }
    }

    @Test fun validTokenSkipsCoreAndStripsHeader() {
        f.addRule(mockRule("m", f.base, MOCK))
        f.server.enqueue(MockResponse().setBody("server"))
        val token = f.core.issuePassThroughToken("outer")
        assertEquals("server", get(PASS_THROUGH_HEADER to token))
        assertNull(f.takeRequest().getHeader(PASS_THROUGH_HEADER))
        assertEquals(0, f.hitCount("m"))
        assertEquals(emptyList(), f.calls.outcomes())
    }

    @Test fun forgedTokenIsStrippedAndRulesApply() {
        f.addRule(modifyRule("r", f.base, "request", """[{"op":"setHeader","name":"X-R","value":"1"}]"""))
        f.server.enqueue(MockResponse().setBody("server"))
        assertEquals("server", get(PASS_THROUGH_HEADER to "0".repeat(32)))
        val sent = f.takeRequest()
        assertNull(sent.getHeader(PASS_THROUGH_HEADER))
        assertEquals("1", sent.getHeader("X-R"))
        assertEquals(1, f.hitCount("r"))
    }

    @Test fun stripsEveryMarkerHeaderCaseInsensitively() {
        f.server.enqueue(MockResponse().setBody("server"))
        get("x-necto-interceptor-pass" to "a", "X-NECTO-INTERCEPTOR-PASS" to "b")
        assertNull(f.takeRequest().getHeader(PASS_THROUGH_HEADER))
    }

    @Test fun nullCoreOnlyStripsHeader() {
        f.server.enqueue(MockResponse().setBody("server"))
        val client = f.client { addInterceptor(NetworkInterceptorOkHttp(null as NetworkInterceptorCore?)) }
        val body =
            client
                .newCall(
                    Request
                        .Builder()
                        .url(f.base)
                        .header(PASS_THROUGH_HEADER, "x")
                        .build(),
                ).execute()
                .use { it.body!!.string() }
        assertEquals("server", body)
        assertNull(f.takeRequest().getHeader(PASS_THROUGH_HEADER))
    }

    @Test fun networkInterceptorPassesThroughAndWarnsOnce() {
        f.addRule(mockRule("m", f.base, MOCK))
        f.server.enqueue(MockResponse().setBody("one"))
        f.server.enqueue(MockResponse().setBody("two"))
        val client = f.client { addNetworkInterceptor(f.interceptor) }
        val bodies =
            List(2) {
                client
                    .newCall(Request.Builder().url(f.base).build())
                    .execute()
                    .use { it.body!!.string() }
            }
        assertEquals(listOf("one", "two"), bodies)
        assertEquals(0, f.hitCount("m"))
        assertEquals(1, f.logger.warnings().count { it.contains("network interceptor") })
    }
}
