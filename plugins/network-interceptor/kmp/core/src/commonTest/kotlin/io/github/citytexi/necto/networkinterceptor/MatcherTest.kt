package io.github.citytexi.necto.networkinterceptor

import io.github.citytexi.necto.networkinterceptor.internal.Glob
import io.github.citytexi.necto.networkinterceptor.internal.ruleMatches
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MatcherTest {
    private fun match(json: String) = Json.parseToJsonElement(json).jsonObject

    @Test
    fun globBasics() {
        assertTrue(Glob.matches("*", "https://anything/at/all?x=1"))
        assertTrue(Glob.matches("https://a/*/p", "https://a/x/y/p"))
        assertTrue(Glob.matches("https://a/?", "https://a/x"))
        assertFalse(Glob.matches("https://a/?", "https://a/xy"))
        assertTrue(Glob.matches("a\\*b", "a*b"))
        assertFalse(Glob.matches("a\\*b", "aXb"))
        assertTrue(Glob.matches("a\\\\b", "a\\b"))
        assertFalse(Glob.matches("https://a/x", "https://a/xy"))
        assertFalse(Glob.matches("https://A/", "https://a/"))
    }

    @Test
    fun globValidity() {
        assertFalse(Glob.isValid("abc\\"))
        assertTrue(Glob.isValid("abc\\\\"))
        assertTrue(Glob.isValid("*"))
        assertFalse(Glob.matches("abc\\", "abc\\"))
    }

    @Test
    fun globIsLinearOnPathologicalInput() {
        val pattern = "*a".repeat(40) + "b"
        assertFalse(Glob.matches(pattern, "a".repeat(5000)))
    }

    @Test
    fun exact() {
        val m = match("""{"url":{"type":"exact","value":"https://a/x"}}""")
        assertTrue(ruleMatches(m, "GET", "https://a/x"))
        assertFalse(ruleMatches(m, "GET", "https://a/x?q=1"))
    }

    @Test
    fun method() {
        val m = match("""{"method":"GET","url":{"type":"glob","value":"*"}}""")
        assertTrue(ruleMatches(m, "GET", "https://a/"))
        assertFalse(ruleMatches(m, "POST", "https://a/"))
        val any = match("""{"url":{"type":"glob","value":"*"}}""")
        assertTrue(ruleMatches(any, "POST", "https://a/"))
    }

    @Test
    fun caseSensitive() {
        val m = match("""{"url":{"type":"exact","value":"https://A/"}}""")
        assertFalse(ruleMatches(m, "GET", "https://a/"))
    }
}
