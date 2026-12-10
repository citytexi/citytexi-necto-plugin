package io.github.citytexi.necto.networkinterceptor

import io.github.citytexi.necto.networkinterceptor.internal.JsonPatch
import io.github.citytexi.necto.networkinterceptor.internal.PatchFailure
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class JsonPatchTest {
    private fun j(s: String): JsonElement = Json.parseToJsonElement(s)

    private fun run(
        doc: String,
        patch: String,
    ): JsonElement = JsonPatch.apply(j(doc), j(patch) as JsonArray)

    private fun check(
        doc: String,
        patch: String,
        expected: String,
    ) = assertEquals(j(expected), run(doc, patch))

    private fun fails(
        doc: String,
        patch: String,
    ) {
        assertFailsWith<PatchFailure> { run(doc, patch) }
    }

    /** RFC 6902 section 4.3: replace changes the element in place; the array keeps its length. */
    @Test fun replaceArrayElementKeepsTheOthers() {
        check("[1,2,3]", """[{"op":"replace","path":"/0","value":9}]""", "[9,2,3]")
        check("[1,2,3]", """[{"op":"replace","path":"/1","value":9}]""", "[1,9,3]")
        check("[1,2,3]", """[{"op":"replace","path":"/2","value":9}]""", "[1,2,9]")
        fails("[1,2,3]", """[{"op":"replace","path":"/3","value":9}]""")
        fails("[1,2,3]", """[{"op":"replace","path":"/-","value":9}]""")
    }

    @Test fun replaceNestedArrayElement() =
        check("""{"a":{"b":[[1,2],[3,4]]}}""", """[{"op":"replace","path":"/a/b/1/0","value":"x"}]""", """{"a":{"b":[[1,2],["x",4]]}}""")

    @Test fun replaceObjectMemberKeepsKeyOrder() {
        val out = run("""{"a":1,"b":2,"c":3}""", """[{"op":"replace","path":"/a","value":9}]""") as JsonObject
        assertEquals(listOf("a", "b", "c"), out.keys.toList())
        assertEquals(j("""{"a":9,"b":2,"c":3}"""), out)
        fails("""{"a":1}""", """[{"op":"replace","path":"/z","value":9}]""")
    }

    @Test fun addObjectMember() =
        check(
            """{"foo":"bar"}""",
            """[{"op":"add","path":"/baz","value":"qux"}]""",
            """{"foo":"bar","baz":"qux"}""",
        )

    @Test fun addArrayElementInsertsAndShifts() =
        check("""{"foo":["bar","baz"]}""", """[{"op":"add","path":"/foo/1","value":"qux"}]""", """{"foo":["bar","qux","baz"]}""")

    @Test fun addArrayAppendWithDash() = check("""{"a":[1]}""", """[{"op":"add","path":"/a/-","value":2}]""", """{"a":[1,2]}""")

    @Test fun addReplacesExistingMember() = check("""{"a":1}""", """[{"op":"add","path":"/a","value":2}]""", """{"a":2}""")

    @Test fun addRoot() = check("""{"a":1}""", """[{"op":"add","path":"","value":[1]}]""", "[1]")

    /** RFC 6901: the empty path is the whole document, so replace swaps it even for a value of another type. */
    @Test fun replaceRoot() {
        check("""{"a":1}""", """[{"op":"replace","path":"","value":{"b":2}}]""", """{"b":2}""")
        check("""{"a":1}""", """[{"op":"replace","path":"","value":[1]}]""", "[1]")
        check("[1]", """[{"op":"replace","path":"","value":"x"}]""", "\"x\"")
    }

    @Test fun addMissingParentFails() = fails("""{"a":1}""", """[{"op":"add","path":"/x/y","value":1}]""")

    @Test fun addArrayIndexPastEndFails() = fails("""[1]""", """[{"op":"add","path":"/3","value":1}]""")

    @Test fun removeObjectMember() = check("""{"baz":"qux","foo":"bar"}""", """[{"op":"remove","path":"/baz"}]""", """{"foo":"bar"}""")

    @Test fun removeArrayElement() =
        check("""{"foo":["bar","qux","baz"]}""", """[{"op":"remove","path":"/foo/1"}]""", """{"foo":["bar","baz"]}""")

    @Test fun removeMissingPathFails() = fails("""{"a":1}""", """[{"op":"remove","path":"/b"}]""")

    @Test fun replaceValue() =
        check("""{"baz":"qux","foo":"bar"}""", """[{"op":"replace","path":"/baz","value":"boo"}]""", """{"baz":"boo","foo":"bar"}""")

    @Test fun replaceMissingFails() = fails("""{"a":1}""", """[{"op":"replace","path":"/b","value":1}]""")

    @Test fun moveValue() =
        check(
            """{"foo":{"bar":"baz","waldo":"fred"},"qux":{"corge":"grault"}}""",
            """[{"op":"move","from":"/foo/waldo","path":"/qux/thud"}]""",
            """{"foo":{"bar":"baz"},"qux":{"corge":"grault","thud":"fred"}}""",
        )

    @Test fun moveArrayElement() =
        check(
            """{"foo":["all","grass","cows","eat"]}""",
            """[{"op":"move","from":"/foo/1","path":"/foo/3"}]""",
            """{"foo":["all","cows","eat","grass"]}""",
        )

    @Test fun moveIntoOwnChildFails() = fails("""{"a":{"b":1}}""", """[{"op":"move","from":"/a","path":"/a/c"}]""")

    @Test fun copyValue() = check("""{"a":{"b":1}}""", """[{"op":"copy","from":"/a","path":"/c"}]""", """{"a":{"b":1},"c":{"b":1}}""")

    @Test fun testPasses() =
        check(
            """{"baz":"qux","foo":["a",2,"c"]}""",
            """[{"op":"test","path":"/baz","value":"qux"},{"op":"test","path":"/foo/1","value":2}]""",
            """{"baz":"qux","foo":["a",2,"c"]}""",
        )

    @Test fun testMismatchFails() = fails("""{"baz":"qux"}""", """[{"op":"test","path":"/baz","value":"bar"}]""")

    @Test fun testNumbersCompareNumerically() = check("""{"a":1}""", """[{"op":"test","path":"/a","value":1.0}]""", """{"a":1}""")

    @Test fun testStringDoesNotEqualNumber() = fails("""{"a":1}""", """[{"op":"test","path":"/a","value":"1"}]""")

    @Test fun escapes() =
        check(
            """{"a/b":1,"m~n":2}""",
            """[{"op":"replace","path":"/a~1b","value":10},{"op":"replace","path":"/m~0n","value":20}]""",
            """{"a/b":10,"m~n":20}""",
        )

    @Test fun leadingZeroIndexFails() = fails("""[1,2]""", """[{"op":"remove","path":"/01"}]""")

    @Test fun pointerWithoutSlashFails() = fails("""{"a":1}""", """[{"op":"remove","path":"a"}]""")

    @Test fun laterFailureFailsWholePatch() =
        fails(
            """{"a":1}""",
            """[{"op":"replace","path":"/a","value":2},{"op":"remove","path":"/zzz"}]""",
        )

    @Test fun malformedOpDoesNotCrash() {
        fails("""{"a":1}""", """[{"op":"add","path":"/b"}]""")
        fails("""{"a":1}""", """[{"op":"bogus","path":"/a"}]""")
        fails("""{"a":1}""", """[5]""")
    }
}
