package io.github.citytexi.necto.networkinterceptor

import io.github.citytexi.necto.networkinterceptor.internal.BodyState
import io.github.citytexi.necto.networkinterceptor.internal.Message
import io.github.citytexi.necto.networkinterceptor.internal.OperationResult
import io.github.citytexi.necto.networkinterceptor.internal.applyOperations
import io.github.citytexi.necto.networkinterceptor.internal.needsBodyContent
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class RuleOperationsTest {
    private fun ops(s: String) = Json.parseToJsonElement(s) as JsonArray

    private fun bytes(s: String) = BodyState.Bytes(s.encodeToByteArray(), false)

    private fun msg(
        body: BodyState = BodyState.Absent,
        headers: List<Header> = emptyList(),
        status: Int? = 200,
    ) = Message(status, headers, body)

    private fun applied(
        m: Message,
        o: String,
    ): Message {
        val r = applyOperations(m, ops(o))
        return assertIs<OperationResult.Applied>(r).message
    }

    private fun failed(
        m: Message,
        o: String,
    ): OperationResult.Failed = assertIs<OperationResult.Failed>(applyOperations(m, ops(o)))

    @Test fun setStatus() = assertEquals(404, applied(msg(), """[{"op":"setStatus","value":404}]""").status)

    @Test fun setHeaderReplacesAllCaseInsensitive() {
        val m = msg(headers = listOf(header("X-A", "1"), header("Other", "o"), header("x-a", "2")))
        val r = applied(m, """[{"op":"setHeader","name":"X-a","value":"3"}]""")
        assertEquals(listOf("Other" to "o", "X-a" to "3"), r.headers.map { it.name to it.value })
    }

    @Test fun setHeaderAddsWhenAbsent() {
        val r = applied(msg(), """[{"op":"setHeader","name":"A","value":"1"}]""")
        assertEquals(listOf("A" to "1"), r.headers.map { it.name to it.value })
    }

    @Test fun removeHeaderRemovesAll() {
        val m = msg(headers = listOf(header("X-A", "1"), header("Keep", "k"), header("x-a", "2")))
        val r = applied(m, """[{"op":"removeHeader","name":"X-A"}]""")
        assertEquals(listOf("Keep"), r.headers.map { it.name })
    }

    @Test fun headerMatchIsAsciiLowercaseNotLocale() {
        val m = msg(headers = listOf(header("I", "1"), header("ı", "2")))
        val r = applied(m, """[{"op":"removeHeader","name":"i"}]""")
        assertEquals(listOf("ı"), r.headers.map { it.name })
    }

    @Test fun replaceBodyUtf8AndBase64() {
        val r1 = applied(msg(), """[{"op":"replaceBody","body":{"encoding":"utf8","data":"hi"}}]""")
        assertContentEquals("hi".encodeToByteArray(), assertIs<BodyState.Bytes>(r1.body).bytes)
        val r2 = applied(msg(), """[{"op":"replaceBody","body":{"encoding":"base64","data":"QUJD"}}]""")
        val b = assertIs<BodyState.Bytes>(r2.body)
        assertContentEquals(byteArrayOf(65, 66, 67), b.bytes)
        assertFalse(b.isTruncated)
    }

    @Test fun replaceBodyAppliesToTruncatedStreamingNotReadableNotCaptured() {
        for (state in listOf(BodyState.Bytes(ByteArray(3), true), BodyState.Streaming, BodyState.NotReadable, BodyState.NotCaptured)) {
            val r = applied(msg(state), """[{"op":"replaceBody","body":{"encoding":"utf8","data":"x"}}]""")
            assertFalse(assertIs<BodyState.Bytes>(r.body).isTruncated)
        }
    }

    @Test fun patchJsonSerializesWithoutWhitespace() {
        val r = applied(msg(bytes("""{ "a": 1 }""")), """[{"op":"patchJson","patch":[{"op":"add","path":"/b","value":[1,2]}]}]""")
        val b = assertIs<BodyState.Bytes>(r.body)
        assertEquals("""{"a":1,"b":[1,2]}""", b.bytes.decodeToString())
        assertFalse(b.isTruncated)
    }

    @Test fun patchJsonTruncatedIsBodyTooLarge() =
        assertEquals("bodyTooLarge", failed(msg(BodyState.Bytes("{}".encodeToByteArray(), true)), PATCH).reason)

    @Test fun patchJsonAbsentOrNonJsonIsBodyNotJson() {
        assertEquals("bodyNotJson", failed(msg(BodyState.Absent), PATCH).reason)
        assertEquals("bodyNotJson", failed(msg(bytes("not json")), PATCH).reason)
        assertEquals("bodyNotJson", failed(msg(BodyState.Bytes(byteArrayOf(0x7b, -1, 0x7d), false)), PATCH).reason)
    }

    @Test fun patchJsonStreamingAndNotReadable() {
        assertEquals("streamingBody", failed(msg(BodyState.Streaming), PATCH).reason)
        assertEquals("bodyNotReadable", failed(msg(BodyState.NotReadable), PATCH).reason)
    }

    @Test fun patchJsonOnNotCapturedIsProgrammingError() {
        val e = assertFailsWith<IllegalStateException> { applyOperations(msg(BodyState.NotCaptured), ops(PATCH)) }
        assertEquals("patchJson needs buffered body but body was not captured", e.message)
    }

    @Test fun replaceBodyWithUndecodableBodyIsUnsupported() {
        val badBase64 = failed(msg(), """[{"op":"replaceBody","body":{"encoding":"base64","data":"!!!"}}]""")
        assertEquals("unsupportedOperation", badBase64.reason)
        assertEquals("Unsupported or malformed operation at index 0: replaceBody", badBase64.message)
        val badEncoding = failed(msg(), """[{"op":"replaceBody","body":{"encoding":"hex","data":"00"}}]""")
        assertEquals("unsupportedOperation", badEncoding.reason)
    }

    @Test fun patchFailedReason() {
        val f = failed(msg(bytes("{}")), """[{"op":"patchJson","patch":[{"op":"remove","path":"/nope"}]}]""")
        assertEquals("patchFailed", f.reason)
        assertTrue(f.message.isNotEmpty())
    }

    @Test fun secondOpFailureLeavesOriginalUntouched() {
        val original = msg(bytes("{}"), listOf(header("A", "1")))
        val r =
            applyOperations(
                original,
                ops(
                    """[{"op":"setHeader","name":"A","value":"2"},{"op":"setStatus","value":500},""" +
                        """{"op":"patchJson","patch":[{"op":"remove","path":"/x"}]}]""",
                ),
            )
        assertIs<OperationResult.Failed>(r)
        assertEquals(200, original.status)
        assertEquals("1", original.headers.single().value)
        assertEquals("{}", assertIs<BodyState.Bytes>(original.body).bytes.decodeToString())
    }

    @Test fun successDoesNotMutateOriginal() {
        val original = msg(headers = listOf(header("A", "1")))
        val copy = applied(original, """[{"op":"setHeader","name":"A","value":"2"}]""")
        assertEquals("1", original.headers.single().value)
        assertEquals("2", copy.headers.single().value)
    }

    @Test fun replaceBodyThenPatchJsonInOneRule() {
        val r =
            applied(
                msg(BodyState.Streaming),
                """[{"op":"replaceBody","body":{"encoding":"utf8","data":"{}"}},""" +
                    """{"op":"patchJson","patch":[{"op":"add","path":"/a","value":1}]}]""",
            )
        assertEquals("""{"a":1}""", assertIs<BodyState.Bytes>(r.body).bytes.decodeToString())
    }

    @Test fun needsBodyContent() {
        assertTrue(needsBodyContent(ops(PATCH)))
        assertFalse(needsBodyContent(ops("""[{"op":"setStatus","value":200},{"op":"removeHeader","name":"a"}]""")))
    }

    @Test fun unknownOpFailsAsUnsupported() {
        val f = failed(msg(), """[{"op":"mystery"}]""")
        assertEquals("unsupportedOperation", f.reason)
        assertTrue("mystery" in f.message)
    }

    @Test fun unknownOpAfterSetStatusLeavesOriginalUntouched() {
        val original = msg()
        val f = failed(original, """[{"op":"setStatus","value":500},{"op":"newerOp"}]""")
        assertEquals("unsupportedOperation", f.reason)
        assertEquals(200, original.status)
    }

    @Test fun malformedKnownOpFailsAsUnsupported() {
        assertEquals("unsupportedOperation", failed(msg(), """[{"op":"setHeader","name":"A"}]""").reason)
        assertEquals("unsupportedOperation", failed(msg(), """[{"op":"setHeader","name":"A","value":1}]""").reason)
        assertEquals("unsupportedOperation", failed(msg(), """[{"op":"setStatus","value":99}]""").reason)
        assertEquals("unsupportedOperation", failed(msg(), """[{"op":"setStatus","value":"200"}]""").reason)
        assertEquals("unsupportedOperation", failed(msg(), """[{"op":"removeHeader"}]""").reason)
        assertEquals("unsupportedOperation", failed(msg(), """[{"op":"replaceBody"}]""").reason)
        assertEquals("unsupportedOperation", failed(msg(), """[{"op":"patchJson"}]""").reason)
    }

    @Test fun unsupportedMessageNamesIndexAndOp() {
        val f = failed(msg(), """[{"op":"setStatus","value":404},{"op":"setHeader"}]""")
        assertEquals("unsupportedOperation", f.reason)
        assertEquals("Unsupported or malformed operation at index 1: setHeader", f.message)
    }

    @Test fun unsupportedMessageWithoutOpNameUsesQuestionMark() {
        for (second in listOf("{}", "1")) {
            val f = failed(msg(), """[{"op":"setStatus","value":404},$second]""")
            assertEquals("unsupportedOperation", f.reason, second)
            assertEquals("Unsupported or malformed operation at index 1: ?", f.message, second)
        }
    }

    @Test fun needsBodyContentSeesPatchJsonAfterUnknownOp() {
        assertTrue(needsBodyContent(ops("""[{"op":"newerOp"},{"op":"patchJson","patch":[]}]""")))
    }

    private companion object {
        const val PATCH = """[{"op":"patchJson","patch":[{"op":"add","path":"/a","value":1}]}]"""
    }
}
