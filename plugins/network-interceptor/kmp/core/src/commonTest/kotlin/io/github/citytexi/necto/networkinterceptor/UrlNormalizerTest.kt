package io.github.citytexi.necto.networkinterceptor

import kotlin.test.Test
import kotlin.test.assertEquals

class UrlNormalizerTest {
    @Test
    fun contractTable() {
        assertEquals("https://api.example.com/users?id=1", normalizeUrl("HTTPS://API.Example.com:443/users?id=1#top"))
        assertEquals("http://example.com/", normalizeUrl("http://example.com"))
        assertEquals(
            "https://example.com:8443/a~b/%2Fc?q=%E2%82%AC",
            normalizeUrl("https://example.com:8443/a%7eb/%2fc?q=%e2%82%ac"),
        )
        assertEquals("https://example.com/search?q=a+b&lang=ko", normalizeUrl("https://example.com/search?q=a+b&lang=ko"))
    }

    @Test
    fun ports() {
        assertEquals("http://h/", normalizeUrl("http://h:80/"))
        assertEquals("https://h:8080/", normalizeUrl("https://h:8080"))
        assertEquals("http://h:443/", normalizeUrl("http://h:443/"))
    }

    @Test
    fun leftAsIs() {
        assertEquals("https://h/a/./b/../c", normalizeUrl("https://h/a/./b/../c"))
        assertEquals("https://h/?", normalizeUrl("https://h/?"))
        assertEquals("https://h/Path?B=1&a=2", normalizeUrl("https://h/Path?B=1&a=2"))
    }

    @Test
    fun percentEncoding() {
        assertEquals("https://h/A", normalizeUrl("https://h/%41"))
        assertEquals("https://h/%3A", normalizeUrl("https://h/%3a"))
        assertEquals("https://h/%zz%4", normalizeUrl("https://h/%zz%4"))
    }

    @Test
    fun emptyPathWithQueryOrFragment() {
        assertEquals("https://h/?x=1", normalizeUrl("https://h?x=1"))
        assertEquals("https://h/", normalizeUrl("https://h#f"))
    }
}
