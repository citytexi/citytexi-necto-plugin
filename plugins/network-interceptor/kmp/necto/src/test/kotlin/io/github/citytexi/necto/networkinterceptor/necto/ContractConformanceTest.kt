@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.github.citytexi.necto.networkinterceptor.necto

import im.toss.necto.model.NectoJsonSchema
import io.github.citytexi.necto.networkinterceptor.BodyPresence
import io.github.citytexi.necto.networkinterceptor.CallOutcome
import io.github.citytexi.necto.networkinterceptor.CapturedBody
import io.github.citytexi.necto.networkinterceptor.RequestDecision
import io.github.citytexi.necto.networkinterceptor.RequestHead
import io.github.citytexi.necto.networkinterceptor.RequestStep
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Contract section 10: the `json <operation> <input|output> [invalid]` examples in contract.md, checked against the
 * schemas in the panel manifest with Necto's own validator, and the handlers' answers to the valid inputs.
 */
class ContractConformanceTest {
    private class Example(
        val line: Int,
        val operation: String,
        val direction: String,
        val invalid: Boolean,
        val value: JsonElement,
    )

    private val examples: List<Example> = parseExamples(repoFile("networkInterceptor.contract").readLines())
    private val operations: Map<String, JsonObject> =
        repoManifest()["operations"]!!
            .jsonArray
            .map { it.jsonObject }
            .associateBy { it["id"]!!.jsonPrimitive.content }

    private fun schema(
        operation: String,
        direction: String,
    ): JsonObject = operations.getValue(operation).getValue("${direction}Schema").jsonObject

    private fun failure(
        value: JsonElement,
        schema: JsonObject,
    ): NectoJsonSchema.ValidationFailure? = NectoJsonSchema.validate(value.toNectoJson(), schema.toNectoJson())

    private fun assertOutputValid(
        operation: String,
        output: JsonElement,
        context: String,
    ) {
        assertNull(failure(output, schema(operation, "output")), "$operation output from $context: $output")
    }

    @Test fun examplesExistForEveryOperation() {
        assertEquals(operations.keys, examples.map { it.operation }.toSet())
        assertTrue(examples.any { it.direction == "input" && !it.invalid })
        assertTrue(examples.any { it.direction == "output" })
    }

    @Test fun validExamplesPassAndInvalidExamplesFailTheManifestSchemas() {
        for (example in examples) {
            val result = failure(example.value, schema(example.operation, example.direction))
            val where = "contract.md line ${example.line} (${example.operation} ${example.direction})"
            if (example.invalid) assertNotNull(result, "$where should be rejected") else assertNull(result, "$where: $result")
        }
    }

    @Test fun handlerOutputsForExampleInputsPassTheOutputSchemas() =
        runTest {
            val sink = RecordingSink()
            registerOperations(testCore(backgroundScope), repoManifest(), sink)
            for (example in examples.filter { it.direction == "input" && !it.invalid }) {
                val name = PREFIX + example.operation
                val context = "contract.md line ${example.line}"
                val once = sink.once[name]
                if (once != null) {
                    assertOutputValid(example.operation, once.body(example.value), context)
                } else {
                    // Without a pending breakpoint the stream sends nothing; it must still accept the input.
                    val stream = sink.streams.getValue(name)
                    val job = launch { stream.body(example.value) { assertOutputValid(example.operation, it, context) } }
                    runCurrent()
                    job.cancel()
                }
            }
        }

    @Test fun breakpointEventsAndResumeAnswersPassTheOutputSchemas() =
        runTest {
            val core = testCore(backgroundScope)
            val sink = RecordingSink()
            registerOperations(core, repoManifest(), sink)
            // The contract's request-breakpoint example rule (POST https://api.example.com/orders).
            val breakpointRule =
                examples.first {
                    it.operation == "rules.set" &&
                        it.direction == "input" &&
                        !it.invalid &&
                        it.value.jsonObject["rule"]!!
                            .jsonObject["action"]!!
                            .jsonObject["type"]!!
                            .jsonPrimitive.content == "breakpoint"
                }
            sink.once.getValue(PREFIX + "rules.set").body(breakpointRule.value)

            val events = Channel<JsonElement>(Channel.UNLIMITED)
            val observer =
                launch {
                    sink.streams.getValue(PREFIX + "intercepts.observe").body(JsonObject(emptyMap())) { events.send(it) }
                }
            runCurrent()

            val head =
                RequestHead {
                    method = "POST"
                    url = "https://api.example.com/orders"
                    headers = listOf(header("Content-Type", "application/json"))
                    body = BodyPresence.READABLE
                }
            val call =
                async {
                    val step: RequestStep = core.beginCall("c1", head)
                    if (step is RequestStep.NeedBody) {
                        val bytes = """{"itemId":42,"count":1}""".encodeToByteArray()
                        core.provideRequestBody("c1", CapturedBody { this.bytes = bytes })
                    } else {
                        step
                    }
                }
            runCurrent()

            val paused = events.receive()
            assertOutputValid("intercepts.observe", paused, "a request breakpoint")
            val interceptId =
                paused.jsonObject["intercept"]!!
                    .jsonObject["id"]!!
                    .jsonPrimitive.content

            val resume = sink.once.getValue(PREFIX + "intercepts.resume")
            val resumed = resume.body(json("""{"interceptId":"$interceptId","action":"continue"}"""))
            assertEquals(json("""{"resumed":true}"""), resumed)
            assertOutputValid("intercepts.resume", resumed, "resuming a pause")
            runCurrent()

            assertOutputValid("intercepts.observe", events.receive(), "the ended event")
            assertIs<RequestDecision.Proceed>(call.await())

            val late = resume.body(json("""{"interceptId":"$interceptId","action":"abort"}"""))
            assertOutputValid("intercepts.resume", late, "resuming an ended pause")
            core.endCall("c1", CallOutcome.COMPLETED)
            observer.cancel()
        }

    private companion object {
        val FENCE = Regex("""^```json (\S+) (input|output)( invalid)?\s*$""")

        fun parseExamples(lines: List<String>): List<Example> {
            val result = mutableListOf<Example>()
            var index = 0
            while (index < lines.size) {
                val match = FENCE.matchEntire(lines[index])
                if (match == null) {
                    index++
                    continue
                }
                val start = index
                val body = StringBuilder()
                index++
                while (lines[index].trim() != "```") body.appendLine(lines[index++])
                val (operation, direction, invalid) = match.destructured
                result += Example(start + 1, operation, direction, invalid.isNotEmpty(), json(body.toString()))
                index++
            }
            return result
        }
    }
}
