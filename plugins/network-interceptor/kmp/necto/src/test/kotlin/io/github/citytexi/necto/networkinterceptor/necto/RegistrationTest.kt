@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.github.citytexi.necto.networkinterceptor.necto

import im.toss.necto.model.NectoBridgeError
import im.toss.necto.model.NectoBridgeErrorCode
import im.toss.necto.sdk.NectoHost
import im.toss.necto.sdk.NectoSDK
import io.github.citytexi.necto.networkinterceptor.InvalidInputException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RegistrationTest {
    @Test fun registersTheFiveManifestOperationsWithTheirSchemas() =
        runTest {
            val manifest = repoManifest()
            val sink = RecordingSink()
            registerOperations(testCore(backgroundScope), manifest, sink)

            assertEquals(
                listOf("rules.list", "rules.set", "rules.remove", "intercepts.resume").map { PREFIX + it }.toSet(),
                sink.once.keys,
            )
            assertEquals(setOf(PREFIX + "intercepts.observe"), sink.streams.keys)
            for (operation in manifest["operations"]!!.jsonArray.map { it.jsonObject }) {
                val name = PREFIX + operation["id"]!!.jsonPrimitive.content
                val inputSchema = operation["inputSchema"]
                val outputSchema = operation["outputSchema"]
                val once = sink.once[name]
                val stream = sink.streams[name]
                if (once != null) {
                    assertEquals(1, once.version, name)
                    assertEquals(inputSchema, once.inputSchema, name)
                    assertEquals(outputSchema, once.outputSchema, name)
                } else {
                    assertEquals(1, stream!!.version, name)
                    assertEquals(inputSchema, stream.inputSchema, name)
                    assertEquals(outputSchema, stream.outputSchema, name)
                }
            }
        }

    @Test fun relativeNamesComeFromTheManifestBindings() =
        runTest {
            val manifest = repoManifest()
            val sink = RecordingSink()
            registerOperations(testCore(backgroundScope), manifest, sink)
            val bindings =
                manifest["operations"]!!
                    .jsonArray
                    .map {
                        it.jsonObject["binding"]!!
                            .jsonObject["name"]!!
                            .jsonPrimitive.content
                    }.toSet()
            assertEquals(bindings, (sink.once.keys + sink.streams.keys).map { "necto.device.$it" }.toSet())
        }

    @Test fun rejectedRulesSetInputAnswersInvalidInput() =
        runTest {
            val sink = RecordingSink()
            registerOperations(testCore(backgroundScope), repoManifest(), sink)
            val error =
                assertFailsWith<NectoBridgeError> {
                    sink.once.getValue(PREFIX + "rules.set").body(json("""{"rule":{"id":"","enabled":true}}"""))
                }
            assertEquals(NectoBridgeErrorCode.INVALID_INPUT, error.code)
            assertIs<InvalidInputException>(error.cause)
        }

    @Test fun rejectedObserveInputAnswersInvalidInput() =
        runTest {
            val sink = RecordingSink()
            registerOperations(testCore(backgroundScope), repoManifest(), sink)
            val error =
                assertFailsWith<NectoBridgeError> {
                    sink.streams.getValue(PREFIX + "intercepts.observe").body(JsonArray(emptyList())) {}
                }
            assertEquals(NectoBridgeErrorCode.INVALID_INPUT, error.code)
            assertIs<InvalidInputException>(error.cause)
        }

    @Test fun acceptedInputIsAnsweredByTheCore() =
        runTest {
            val sink = RecordingSink()
            registerOperations(testCore(backgroundScope), repoManifest(), sink)
            assertEquals(json("""{"rules":[]}"""), sink.once.getValue(PREFIX + "rules.list").body(JsonObject(emptyMap())))
        }

    @Test fun manifestOperationWithoutHandlerFailsRegistration() =
        runTest {
            val manifest = repoManifest()
            val extra =
                JsonObject(
                    mapOf(
                        "id" to JsonPrimitive("rules.export"),
                        "kind" to JsonPrimitive("once"),
                        "binding" to
                            JsonObject(
                                mapOf(
                                    "name" to JsonPrimitive("necto.device.network-interceptor.rules.export"),
                                    "version" to JsonPrimitive(1),
                                ),
                            ),
                        "inputSchema" to JsonObject(emptyMap()),
                        "outputSchema" to JsonObject(emptyMap()),
                    ),
                )
            val withExtra = JsonObject(manifest + ("operations" to JsonArray(manifest["operations"]!!.jsonArray + extra)))
            assertFailsWith<IllegalStateException> { registerOperations(testCore(backgroundScope), withExtra, RecordingSink()) }
        }

    @Test fun connectionFollowsTheAttachedHost() =
        runTest {
            val status = MutableStateFlow<NectoSDK.Status>(NectoSDK.Status.Stopped)
            var host: NectoHost? = null
            val connection = nectoConnection(status, { host }, backgroundScope + UnconfinedTestDispatcher(testScheduler))
            assertFalse(connection.isConnected.value)

            host = NectoHost("installation")
            status.value = NectoSDK.Status.Connected("com.example.app")
            assertTrue(connection.isConnected.value)

            host = null
            status.value = NectoSDK.Status.Stopped
            assertFalse(connection.isConnected.value)
        }
}
