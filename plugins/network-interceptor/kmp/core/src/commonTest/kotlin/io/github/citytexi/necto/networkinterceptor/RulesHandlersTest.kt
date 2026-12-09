package io.github.citytexi.necto.networkinterceptor

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private class MemStorage(
    var bytes: ByteArray? = null,
) : RuleStorage {
    override suspend fun read(): ByteArray? = bytes

    override suspend fun write(bytes: ByteArray) {
        this.bytes = bytes
    }
}

private object Connected : ConnectionState {
    override val isConnected: StateFlow<Boolean> = MutableStateFlow(true)
}

private fun parse(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject

private fun ruleJson(
    id: String,
    extra: String = "",
): String =
    """
    {"id":"$id","enabled":true,
     "match":{"method":"GET","url":{"type":"glob","value":"https://api.example.com/users/*"}},
     "action":{"type":"breakpoint","target":"request"}$extra}
    """.trimIndent()

private fun setInput(
    id: String,
    extra: String = "",
    index: Int? = null,
): JsonObject = parse("""{"rule":${ruleJson(id, extra)}${if (index != null) ""","index":$index""" else ""}}""")

class RulesHandlersTest {
    private fun TestScope.core(storage: MemStorage = MemStorage()) =
        NetworkInterceptorCore(storage, Connected, NetworkInterceptorConfig { scope = backgroundScope })

    private suspend fun InterceptorHandlers.ids(): List<String> =
        rulesList(JsonObject(emptyMap())).jsonObject["rules"]!!.jsonArray.map { it.jsonObject["id"].toString().trim('"') }

    @Test fun setThenListKeepsOrderAndOutputFields() =
        runTest {
            val h = core().handlers
            h.rulesSet(setInput("a"))
            h.rulesSet(setInput("b"))
            val out = h.rulesList(JsonObject(emptyMap())).jsonObject["rules"]!!.jsonArray
            assertEquals(listOf("a", "b"), out.map { (it.jsonObject["id"] as JsonPrimitive).content })
            assertEquals(JsonPrimitive(0L), out[0].jsonObject["hitCount"])
        }

    @Test fun setOutputMatchesContractShape() =
        runTest {
            val h = core().handlers
            val out = h.rulesSet(setInput("a", ""","remaining":1""")).jsonObject
            assertEquals(setOf("rule"), out.keys)
            val rule = out["rule"]!!.jsonObject
            assertEquals(JsonPrimitive(0L), rule["hitCount"])
            assertEquals(JsonPrimitive(1L), rule["remaining"])
            assertEquals(null, rule["lastError"])
        }

    @Test fun indexPlacesRule() =
        runTest {
            val h = core().handlers
            h.rulesSet(setInput("a"))
            h.rulesSet(setInput("b"))
            h.rulesSet(setInput("c"))
            h.rulesSet(setInput("a", index = 2))
            assertEquals(listOf("b", "c", "a"), h.ids())
        }

    @Test fun rejectedSetLeavesListUnchanged() =
        runTest {
            val h = core().handlers
            h.rulesSet(setInput("a"))
            assertFailsWith<InvalidInputException> {
                h.rulesSet(
                    parse(
                        """{"rule":{"id":"z","enabled":true,"match":{"url":{"type":"glob","value":"abc\\"}},""" +
                            """"action":{"type":"breakpoint","target":"request"}}}""",
                    ),
                )
            }
            assertEquals(listOf("a"), h.ids())
        }

    @Test fun removeMissingIdReturnsFalse() =
        runTest {
            val h = core().handlers
            h.rulesSet(setInput("a"))
            assertEquals(JsonPrimitive(false), h.rulesRemove(parse("""{"id":"nope"}""")).jsonObject["removed"])
            assertEquals(JsonPrimitive(true), h.rulesRemove(parse("""{"id":"a"}""")).jsonObject["removed"])
            assertEquals(emptyList(), h.ids())
        }

    @Test fun reenablingWithRemainingZeroIsRejected() =
        runTest {
            val h = core().handlers
            assertFailsWith<InvalidInputException> { h.rulesSet(setInput("a", ""","remaining":0""")) }
            assertEquals(emptyList(), h.ids())
            h.rulesSet(setInput("a", ""","remaining":1"""))
            assertEquals(listOf("a"), h.ids())
        }

    @Test fun nonObjectAndBadShapeInputsAreRejected() =
        runTest {
            val h = core().handlers
            assertFailsWith<InvalidInputException> { h.rulesList(JsonArray(emptyList())) }
            assertFailsWith<InvalidInputException> { h.rulesSet(JsonPrimitive("x")) }
            assertFailsWith<InvalidInputException> { h.rulesRemove(JsonPrimitive(1)) }
            assertFailsWith<InvalidInputException> { h.rulesRemove(JsonObject(emptyMap())) }
            assertFailsWith<InvalidInputException> { h.rulesSet(setInput("a", index = -1)) }
            assertFailsWith<InvalidInputException> { h.rulesSet(parse("""{"rule":{"enabled":true}}""")) }
        }

    @Test fun handlersWaitForLoad() =
        runTest {
            val seed = MemStorage()
            val first = core(seed)
            first.handlers.rulesSet(setInput("a"))
            val second = core(seed)
            assertEquals(listOf("a"), second.handlers.ids())
        }
}
