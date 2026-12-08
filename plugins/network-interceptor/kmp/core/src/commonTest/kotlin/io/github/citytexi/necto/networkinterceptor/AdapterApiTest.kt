package io.github.citytexi.necto.networkinterceptor

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The values an adapter builds are made with builders, so a field added later never changes a signature. */
class AdapterApiTest {
    @Test
    fun headerBuilder() {
        val h =
            Header {
                name = "X-A"
                value = "1"
            }
        assertEquals("X-A", h.name)
        assertEquals("1", h.value)
        val copy = h.toBuilder().apply { value = "2" }.build()
        assertEquals("X-A", copy.name)
        assertEquals("2", copy.value)
        assertFailsWith<IllegalStateException> { Header { name = "X-A" } }
        assertFailsWith<IllegalStateException> { Header { value = "1" } }
    }

    @Test
    fun requestHeadBuilder() {
        val head =
            RequestHead {
                method = "POST"
                url = "https://a.example/x"
                headers =
                    listOf(
                        Header {
                            name = "A"
                            value = "1"
                        },
                    )
                body = BodyPresence.READABLE
            }
        assertEquals("POST", head.method)
        assertEquals("https://a.example/x", head.url)
        assertEquals(listOf("A"), head.headers.map { it.name })
        assertEquals(BodyPresence.READABLE, head.body)
        val copy = head.toBuilder().apply { method = "PUT" }.build()
        assertEquals("PUT", copy.method)
        assertEquals(head.url, copy.url)
        assertEquals(head.headers, copy.headers)
        assertEquals(head.body, copy.body)
        // Headers default to none; method, url and body presence must be given.
        assertEquals(
            emptyList(),
            RequestHead {
                method = "GET"
                url = "https://a.example/"
                body = BodyPresence.NONE
            }.headers,
        )
        assertFailsWith<IllegalStateException> {
            RequestHead {
                url = "https://a.example/"
                body = BodyPresence.NONE
            }
        }
        assertFailsWith<IllegalStateException> {
            RequestHead {
                method = "GET"
                body = BodyPresence.NONE
            }
        }
        assertFailsWith<IllegalStateException> {
            RequestHead {
                method = "GET"
                url = "https://a.example/"
            }
        }
    }

    @Test
    fun responseHeadBuilder() {
        val head =
            ResponseHead {
                status = 201
                headers =
                    listOf(
                        Header {
                            name = "A"
                            value = "1"
                        },
                    )
                body = BodyPresence.STREAMING
            }
        assertEquals(201, head.status)
        assertEquals(BodyPresence.STREAMING, head.body)
        assertEquals(1, head.headers.size)
        assertEquals(
            404,
            head
                .toBuilder()
                .apply { status = 404 }
                .build()
                .status,
        )
        assertEquals(
            emptyList(),
            ResponseHead {
                status = 204
                body = BodyPresence.NONE
            }.headers,
        )
        assertFailsWith<IllegalStateException> { ResponseHead { body = BodyPresence.NONE } }
        assertFailsWith<IllegalStateException> { ResponseHead { status = 200 } }
    }

    @Test
    fun capturedBodyBuilder() {
        val whole = CapturedBody { bytes = byteArrayOf(1, 2, 3) }
        assertContentEquals(byteArrayOf(1, 2, 3), whole.bytes)
        assertEquals(3L, whole.byteCount) // defaults to the size of bytes
        assertFalse(whole.isTruncated)
        val prefix =
            CapturedBody {
                bytes = byteArrayOf(1)
                byteCount = 600_000
                isTruncated = true
            }
        assertEquals(600_000L, prefix.byteCount)
        assertTrue(prefix.isTruncated)
        val copy =
            prefix
                .toBuilder()
                .apply {
                    isTruncated = false
                    byteCount = null
                }.build()
        assertEquals(1L, copy.byteCount)
        assertFalse(copy.isTruncated)
        assertFailsWith<IllegalStateException> { CapturedBody { byteCount = 1 } }
    }
}
