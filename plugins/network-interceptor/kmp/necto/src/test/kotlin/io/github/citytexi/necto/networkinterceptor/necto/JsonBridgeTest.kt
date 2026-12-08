package io.github.citytexi.necto.networkinterceptor.necto

import im.toss.necto.model.NectoJsonValue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals

class JsonBridgeTest {
    private fun assertRoundTrip(element: JsonElement) {
        assertEquals(element, element.toNectoJson().toJsonElement())
    }

    @Test fun integersStayIntegers() {
        for (value in listOf(0L, 1L, -5L, 200L, 1_765_180_800_000L, 9_007_199_254_740_991L, -9_007_199_254_740_991L)) {
            assertRoundTrip(JsonPrimitive(value))
            assertEquals(NectoJsonValue.Number(value.toDouble()), JsonPrimitive(value).toNectoJson())
        }
        assertEquals(JsonPrimitive(42L), NectoJsonValue.Number(42.0).toJsonElement())
    }

    @Test fun fractionsStayFractions() {
        for (value in listOf(1.5, -0.25, 1e-7, 3.141592653589793, 1.0e300)) assertRoundTrip(JsonPrimitive(value))
        assertEquals(NectoJsonValue.Number(0.5), JsonPrimitive(0.5).toNectoJson())
    }

    @Test fun literalsAndStrings() {
        assertRoundTrip(JsonNull)
        assertRoundTrip(JsonPrimitive(true))
        assertRoundTrip(JsonPrimitive(false))
        assertRoundTrip(JsonPrimitive(""))
        assertRoundTrip(JsonPrimitive("quote \" backslash \\ newline \n tab \t control \u0001 slash / 한글 😀"))
        assertEquals(NectoJsonValue.Str("1"), JsonPrimitive("1").toNectoJson())
        assertEquals(NectoJsonValue.Str("true"), JsonPrimitive("true").toNectoJson())
    }

    @Test fun nestedObjectsAndArrays() {
        val nested =
            JsonObject(
                mapOf(
                    "rule" to
                        JsonObject(
                            mapOf(
                                "id" to JsonPrimitive("r1"),
                                "remaining" to JsonPrimitive(3),
                                "tags" to JsonArray(listOf(JsonPrimitive("a"), JsonNull, JsonArray(emptyList()), JsonObject(emptyMap()))),
                            ),
                        ),
                    "index" to JsonPrimitive(0),
                    "ratio" to JsonPrimitive(0.75),
                ),
            )
        assertRoundTrip(nested)
    }

    @Test fun nectoParsedTextRoundTrips() {
        val text = """{"a":[1,2.5,"x\"y\\z\u0007",{"b":null,"c":false}],"d":{"e":-1}}"""
        val necto = NectoJsonValue.parse(text)
        assertEquals(necto, necto.toJsonElement().toNectoJson())
        assertEquals(json(text), necto.toJsonElement())
    }
}
