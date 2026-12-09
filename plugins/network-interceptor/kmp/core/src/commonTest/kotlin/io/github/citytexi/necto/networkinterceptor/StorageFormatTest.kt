package io.github.citytexi.necto.networkinterceptor

import io.github.citytexi.necto.networkinterceptor.internal.StorageFormat
import io.github.citytexi.necto.networkinterceptor.internal.StoredRule
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class StorageFormatTest {
    private val rule =
        buildJsonObject {
            put("id", "a")
            put("enabled", true)
        }

    @Test fun roundTripKeepsFields() {
        val err =
            buildJsonObject {
                put("reason", "r")
                put("message", "m")
                put("atMilliseconds", 5)
            }
        val bytes = StorageFormat.encode(listOf(StoredRule(rule, 4, 99, err)))
        val d = StorageFormat.decode(bytes)
        assertEquals(1, d.formatVersion)
        val r = d.rules.single()
        assertEquals(rule, r.rule)
        assertEquals(4, r.hitCount)
        assertEquals(99, r.lastHitAtMilliseconds)
        assertEquals(err, r.lastError)
    }

    @Test fun optionalFieldsAbsent() {
        val r = StorageFormat.decode(StorageFormat.encode(listOf(StoredRule(rule, 0, null, null)))).rules.single()
        assertNull(r.lastHitAtMilliseconds)
        assertNull(r.lastError)
    }

    @Test fun unknownFieldsArePreserved() {
        val src = """{"formatVersion":1,"future":{"x":1},"rules":[{"rule":{"id":"a","enabled":true},"hitCount":0,"future":{"y":2}}]}"""
        val d = StorageFormat.decode(src.encodeToByteArray())
        val again = Json.parseToJsonElement(StorageFormat.encode(d.rules, d.extra, d.formatVersion).decodeToString()).jsonObject
        assertEquals(JsonPrimitive(1), again["future"]!!.jsonObject["x"])
        assertEquals(
            JsonPrimitive(2),
            again["rules"]!!.let {
                (it as kotlinx.serialization.json.JsonArray)[0].jsonObject["future"]!!.jsonObject["y"]
            },
        )
    }

    @Test fun higherFormatVersionIsReadAndKept() {
        val src = """{"formatVersion":2,"rules":[{"rule":{"id":"a","enabled":true},"hitCount":1}]}"""
        val d = StorageFormat.decode(src.encodeToByteArray())
        assertEquals(1, d.rules.single().hitCount)
        assertEquals(2, StorageFormat.decode(StorageFormat.encode(d.rules, d.extra, d.formatVersion)).formatVersion)
    }

    @Test fun peekVersionOfUnreadableBytesIsNull() {
        assertNull(StorageFormat.peekVersion("{not json".encodeToByteArray()))
        assertNull(StorageFormat.peekVersion("[]".encodeToByteArray()))
        assertNull(StorageFormat.peekVersion("""{"formatVersion":"1"}""".encodeToByteArray()))
        assertEquals(2, StorageFormat.peekVersion("""{"formatVersion":2,"rules":{}}""".encodeToByteArray()))
    }

    private fun message(src: String) = assertFailsWith<IllegalArgumentException> { StorageFormat.decode(src.encodeToByteArray()) }.message

    @Test fun decodeFailureMessages() {
        assertEquals("storage root is not an object", message("[]"))
        assertEquals("missing formatVersion", message("""{"rules":[]}"""))
        assertEquals("missing rules", message("""{"formatVersion":1}"""))
        assertEquals("rule entry is not an object", message("""{"formatVersion":1,"rules":[1]}"""))
        assertEquals("entry has no rule", message("""{"formatVersion":1,"rules":[{}]}"""))
        assertEquals("rule has no id", message("""{"formatVersion":1,"rules":[{"rule":{}}]}"""))
        assertEquals("rule has empty id", message("""{"formatVersion":1,"rules":[{"rule":{"id":""}}]}"""))
    }

    @Test fun garbageFails() {
        assertFailsWith<Exception> { StorageFormat.decode("{not json".encodeToByteArray()) }
        assertFailsWith<Exception> { StorageFormat.decode("[]".encodeToByteArray()) }
        assertFailsWith<Exception> { StorageFormat.decode("""{"rules":[]}""".encodeToByteArray()) }
    }
}
