package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.BodyChoice
import io.github.citytexi.necto.networkinterceptor.BodyPresence
import io.github.citytexi.necto.networkinterceptor.Header
import io.github.citytexi.necto.networkinterceptor.RequestHead
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RequestEditsTest {
    private val logger = RecordingLogger()
    private val post =
        Request
            .Builder()
            .url("http://example.com/a")
            .post("{}".toRequestBody())
            .build()

    private fun head(
        method: String = "POST",
        url: String = "http://example.com/a",
        headers: List<Header> = emptyList(),
    ) = RequestHead {
        this.method = method
        this.url = url
        this.headers = headers
        body = BodyPresence.READABLE
    }

    private fun bodyText(request: Request): String = Buffer().also { request.body!!.writeTo(it) }.readUtf8()

    @Test fun unparsableUrlAborts() {
        assertFailsWith<NetworkInterceptorAbortedException> {
            RequestEdits.apply(post, head(url = "http://exa mple/"), BodyChoice.Unchanged, logger)
        }
    }

    @Test fun getWithBodyAborts() {
        val e =
            assertFailsWith<NetworkInterceptorAbortedException> {
                RequestEdits.apply(post, head(method = "GET"), BodyChoice.Unchanged, logger)
            }
        assertIs<IllegalArgumentException>(e.cause)
    }

    @Test fun postWithNoneGetsEmptyBody() {
        val edited = RequestEdits.apply(post, head(), BodyChoice.None, logger)
        assertEquals(0, assertNotNull(edited.body).contentLength())
    }

    @Test fun getWithNoneHasNoBody() {
        assertNull(RequestEdits.apply(post, head(method = "GET"), BodyChoice.None, logger).body)
    }

    @Test fun parsedContentTypeBecomesBodyMediaType() {
        val headers = listOf(OkHttpHeaders.header("Content-Type", "text/plain"), OkHttpHeaders.header("Content-Length", "99"))
        val edited = RequestEdits.apply(post, head(headers = headers), BodyChoice.Unchanged, logger)
        assertEquals("text/plain", edited.body!!.contentType().toString())
        assertNull(edited.header("Content-Length"))
        assertEquals("{}", bodyText(edited))
    }

    @Test fun unparsableContentTypeKeptAsHeaderAndWarns() {
        val edited =
            RequestEdits.apply(post, head(headers = listOf(OkHttpHeaders.header("Content-Type", "json"))), BodyChoice.Unchanged, logger)
        assertEquals("json", edited.header("Content-Type"))
        assertNull(edited.body!!.contentType())
        assertEquals(1, logger.warnings().size)
    }
}
