package io.github.citytexi.necto.networkinterceptor

import io.github.citytexi.necto.networkinterceptor.internal.BodyDecoder
import io.github.citytexi.necto.networkinterceptor.internal.PausedSnapshot
import io.github.citytexi.necto.networkinterceptor.internal.Validator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ValidatorTest {
    private fun obj(s: String): JsonObject = Json.parseToJsonElement(s).jsonObject

    private fun rule(
        action: String,
        match: String = """{"url":{"type":"glob","value":"*"}}""",
    ) = obj("""{"rule":{"id":"r","enabled":true,"match":$match,"action":$action}}""")

    private fun badRule(
        action: String,
        match: String = """{"url":{"type":"glob","value":"*"}}""",
    ) {
        assertFailsWith<InvalidInputException> { Validator.checkRulesSet(rule(action, match)) }
    }

    private fun modify(
        op: String,
        target: String = "response",
    ) = """{"type":"modify","target":"$target","operations":[$op]}"""

    private val reqPaused = PausedSnapshot("request", true, false)
    private val resPaused = PausedSnapshot("response", false, true)
    private val truncated = PausedSnapshot("request", false, false)

    private fun badResume(
        json: String,
        paused: PausedSnapshot = reqPaused,
    ) {
        assertFailsWith<InvalidInputException> { Validator.checkResume(obj(json), paused) }
    }

    private fun resume(edit: String) = """{"interceptId":"i","action":"continue",$edit}"""

    @Test
    fun contractExamplesPass() {
        contractRulesSet.forEach { Validator.checkRulesSet(obj(it)) }
        contractResume.forEach {
            val input = obj(it)
            val target = if (input.containsKey("response")) "response" else "request"
            Validator.checkResume(input, PausedSnapshot(target, true, true))
        }
    }

    @Test
    fun mockWithoutResponse() = badRule("""{"type":"mock"}""")

    @Test
    fun mockWithTarget() = badRule("""{"type":"mock","target":"request","response":{"status":200}}""")

    @Test
    fun breakpointWithOperations() = badRule("""{"type":"breakpoint","target":"request","operations":[{"op":"removeHeader","name":"a"}]}""")

    @Test
    fun modifyWithResponse() =
        badRule("""{"type":"modify","target":"response","response":{"status":200},"operations":[{"op":"removeHeader","name":"a"}]}""")

    @Test
    fun setStatusOnRequest() = badRule(modify("""{"op":"setStatus","value":200}""", "request"))

    @Test
    fun setStatusOutOfRange() {
        badRule(modify("""{"op":"setStatus","value":99}"""))
        badRule(modify("""{"op":"setStatus","value":1000}"""))
        Validator.checkRulesSet(rule(modify("""{"op":"setStatus","value":100}""")))
        Validator.checkRulesSet(rule(modify("""{"op":"setStatus","value":999}""")))
    }

    @Test
    fun setStatusNonInteger() {
        badRule(modify("""{"op":"setStatus","value":"200"}"""))
        badRule(modify("""{"op":"setStatus","value":200.5}"""))
    }

    @Test
    fun setHeaderBadName() = badRule(modify("""{"op":"setHeader","name":"X Bad","value":"v"}"""))

    @Test
    fun setHeaderBadValue() {
        badRule(modify("""{"op":"setHeader","name":"X-A","value":"a\nb"}"""))
        badRule(modify("""{"op":"setHeader","name":"X-A","value":"é"}"""))
        Validator.checkRulesSet(rule(modify("""{"op":"setHeader","name":"X-A","value":"a b\tc"}""")))
    }

    @Test
    fun patchMoveWithoutFrom() = badRule(modify("""{"op":"patchJson","patch":[{"op":"move","path":"/a"}]}"""))

    @Test
    fun patchAddWithoutValue() = badRule(modify("""{"op":"patchJson","patch":[{"op":"add","path":"/a"}]}"""))

    @Test
    fun patchBadPointer() {
        badRule(modify("""{"op":"patchJson","patch":[{"op":"remove","path":"a/b"}]}"""))
        Validator.checkRulesSet(rule(modify("""{"op":"patchJson","patch":[{"op":"add","path":"/a~1b","value":null}]}""")))
    }

    @Test
    fun globEndingWithBackslash() =
        badRule("""{"type":"breakpoint","target":"request"}""", """{"url":{"type":"glob","value":"https://a/\\"}}""")

    @Test
    fun methodLowercase() =
        badRule("""{"type":"breakpoint","target":"request"}""", """{"method":"get","url":{"type":"exact","value":"x"}}""")

    @Test
    fun matchFieldsWrongType() {
        badRule("""{"type":"breakpoint","target":"request"}""", """{"method":5,"url":{"type":"exact","value":"x"}}""")
        badRule("""{"type":"breakpoint","target":"request"}""", """{"url":{"type":"exact","value":5}}""")
    }

    @Test
    fun bodyBadBase64() = badRule(modify("""{"op":"replaceBody","body":{"encoding":"base64","data":"!!!"}}"""))

    @Test
    fun bodyBadBase64Message() {
        val e = assertFailsWith<InvalidInputException> { BodyDecoder.decode(obj("""{"encoding":"base64","data":"!!!"}""")) }
        assertEquals("body.data is not valid base64", e.message)
    }

    @Test
    fun bodyTooLarge() {
        val over = "A".repeat(524_289)
        val ok = "A".repeat(524_288)
        // Over the input cap too, so both limits reject; BodyDecoder.decode alone checks the body cap.
        assertFailsWith<InvalidInputException> { BodyDecoder.decode(obj("""{"encoding":"utf8","data":"$over"}""")) }
        assertEquals(524_288, BodyDecoder.decode(obj("""{"encoding":"utf8","data":"$ok"}""")).size)
        val b64 = "QUJD".repeat(524_289 / 3 + 1)
        assertFailsWith<InvalidInputException> { BodyDecoder.decode(obj("""{"encoding":"base64","data":"$b64"}""")) }
        assertContentEquals(byteArrayOf(65, 66, 67), BodyDecoder.decode(obj("""{"encoding":"base64","data":"QUJD"}""")))
    }

    @Test
    fun inputOverLimit() {
        val prefix =
            """{"rule":{"id":"r","enabled":true,"match":{"url":{"type":"glob","value":"*"}},""" +
                """"action":{"type":"mock","response":{"status":200,"body":{"encoding":"utf8","data":""""
        val suffix = """"}}}}}"""
        val fixed = prefix.length + suffix.length
        val atLimit = obj(prefix + "a".repeat(INPUT_BYTE_LIMIT - fixed) + suffix)
        assertEquals(INPUT_BYTE_LIMIT, Validator.serializedByteCount(atLimit))
        Validator.checkRulesSet(atLimit)
        val over = obj(prefix + "a".repeat(INPUT_BYTE_LIMIT - fixed + 1) + suffix)
        assertEquals(INPUT_BYTE_LIMIT + 1, Validator.serializedByteCount(over))
        assertFailsWith<InvalidInputException> { Validator.checkRulesSet(over) }
    }

    @Test
    fun mockHeadersBad() {
        badRule("""{"type":"mock","response":{"status":200,"headers":[{"name":"A B","value":"v"}]}}""")
        badRule("""{"type":"mock","response":{"status":200,"headers":[{"name":"A","value":"é"}]}}""")
        badRule("""{"type":"mock","response":{"status":99}}""")
    }

    @Test
    fun serializedByteCount() {
        assertEquals(11, Validator.serializedByteCount(obj("""{"a":"é/"}""")))
    }

    @Test
    fun fieldNotMatchingTarget() {
        badResume(resume(""""response":{"status":200}"""), reqPaused)
        badResume(resume(""""request":{"method":"GET"}"""), resPaused)
    }

    @Test
    fun bodyOnTruncated() {
        badResume(resume(""""request":{"body":{"encoding":"utf8","data":"x"}}"""), truncated)
        Validator.checkResume(obj(resume(""""request":{"method":"PUT"}""")), truncated)
    }

    @Test
    fun abortWithEdits() {
        badResume("""{"interceptId":"i","action":"abort","request":{"method":"GET"}}""")
        Validator.checkResume(obj("""{"interceptId":"i","action":"abort"}"""), reqPaused)
    }

    @Test
    fun badUrl() {
        badResume(resume(""""request":{"url":"ftp://x"}"""))
        badResume(resume(""""request":{"url":"/rel"}"""))
        badResume(resume(""""request":{"url":"http://"}"""))
        Validator.checkResume(obj(resume(""""request":{"url":"https://a.example/x?q=1"}""")), reqPaused)
    }

    private fun goodUrl(url: String) = Validator.checkResume(obj(resume(""""request":{"url":${JsonPrimitive(url)}}""")), reqPaused)

    private fun badUrl(url: String) = badResume(resume(""""request":{"url":${JsonPrimitive(url)}}"""))

    @Test
    fun urlPortMustBeNumericInRange() {
        badUrl("http://host:abc/")
        badUrl("http://host:99999/")
        badUrl("http://host:65536/")
        badUrl("http://host:99999999999999999999/")
        badUrl("http://host:-1/")
        badUrl("http://host:+80/")
        badUrl("http://host:8 0/")
        badUrl("http://host:80:81/")
        // Ktor reads port 0 as "not set" and sends to the scheme's default port: reject instead of redirecting.
        badUrl("http://host:0/")
        goodUrl("http://host:1/")
        goodUrl("http://host:65535/")
        goodUrl("http://host:080/x")
        goodUrl("http://user:pw@host:8080/x")
        goodUrl("http://[::1]:8080/x")
        goodUrl("http://[::1]/x")
    }

    /** RFC 3986 section 3.2.3: an empty port after ':' is allowed and means the scheme's default port. */
    @Test
    fun urlEmptyPortIsTheDefaultPort() {
        goodUrl("http://host:/x")
        goodUrl("http://host:")
        goodUrl("http://[::1]:/x")
    }

    @Test
    fun urlAuthorityRejectsForbiddenCharacters() {
        for (c in listOf("\\", "<", ">", "\"", "{", "}", "|", "^", "`")) {
            badUrl("http://ho${c}st/x")
            badUrl("http://us${c}er@host/x")
        }
        badUrl("http://host\\@evil/x")
        badUrl("http://a@b@host/x")
        badUrl("http://[::1/x")
        badUrl("http://[::1]x/x")
        badUrl("http://ho[st/x")
        badUrl("http://[]/x")
        badUrl("http://user@/x")
        badUrl("http://:80/x")
        goodUrl("http://a-b.c_d~e%41!\$&'()*+,;=@x.example/p")
    }

    /** Hosts OkHttp refuses with IllegalArgumentException, which would otherwise escape from inside the engine. */
    @Test
    fun urlHostPercentEscapesAreCheckedAfterDecoding() {
        badUrl("http://ho%2Fst/x")
        badUrl("http://ho%20st/x")
        badUrl("http://ho%3Ast/x")
        badUrl("http://ho%/x")
        badUrl("http://ho%4/x")
        badUrl("http://ho%zz/x")
        badUrl("http://ho%+1st/x")
        badUrl("http://ho%FFst/x") // not UTF-8
        goodUrl("http://ho%41st/x")
        goodUrl("http://b%C3%BCcher.example/x")
    }

    @Test
    fun urlHostLabelsMustNotBeEmpty() {
        badUrl("http://a..b/x")
        badUrl("http://.a/x")
        badUrl("http://./x")
        badUrl("http://a.b../x")
        badUrl("http://a\u3002\u3002b/x")
        goodUrl("http://a.example./x") // one trailing dot: the absolute DNS name
    }

    @Test
    fun urlBracketedHostMustBeAnIpv6Literal() {
        badUrl("http://[zz]/x")
        badUrl("http://[1:2:3:4:5:6:7:8:9]/x")
        badUrl("http://[1::2::3]/x")
        badUrl("http://[12345::]/x")
        badUrl("http://[:1]/x")
        badUrl("http://[1:]/x")
        badUrl("http://[1:2:3:4:5:6:7]/x")
        badUrl("http://[::256.0.0.1]/x")
        badUrl("http://[::1.2.3]/x")
        badUrl("http://[::1%25eth0]/x")
        badUrl("http://[v1.x]/x")
        goodUrl("http://[::]/x")
        goodUrl("http://[::1]/x")
        goodUrl("http://[2001:db8::1]:8080/x")
        goodUrl("http://[1:2:3:4:5:6:7:8]/x")
        goodUrl("http://[1:2:3:4:5:6:7::]/x")
        goodUrl("http://[::ffff:192.0.2.1]/x")
        goodUrl("http://[1:2:3:4:5:6:1.2.3.4]/x")
        goodUrl("http://[ABCD:ef01::]/x")
    }

    @Test
    fun urlHostMustBeAValidIdn() {
        badUrl("http://" + "a".repeat(64) + ".example/x")
        goodUrl("http://" + "a".repeat(63) + ".example/x")
        // 4 labels of 63 plus 3 dots = 255 characters, over the 253 of a DNS name.
        badUrl("http://" + List(4) { "a".repeat(63) }.joinToString(".") + "/x")
        goodUrl("http://" + List(3) { "a".repeat(63) }.joinToString(".") + "." + "a".repeat(61) + "/x")
        // A label whose punycode form ("xn--" + encoding) is longer than 63 characters.
        badUrl("http://" + "\u00fc".repeat(60) + ".example/x")
        // Boundaries from RFC 3492: 57 x U+00FC encodes to 59 characters (63 with "xn--"), 58 to 60.
        goodUrl("http://" + "\u00fc".repeat(57) + ".example/x")
        badUrl("http://" + "\u00fc".repeat(58) + ".example/x")
        goodUrl("http://" + "a".repeat(55) + "\u00fc.example/x")
        badUrl("http://" + "a".repeat(56) + "\u00fc.example/x")
        badUrl("http://a\uFDD0b.example/x") // noncharacter
        badUrl("http://a\uE000b.example/x") // private use
        badUrl("http://a\u200Eb.example/x") // change display property
        badUrl("http://a\uD800b.example/x") // lone surrogate
        badUrl("http://a\u0085b.example/x") // C1 control
        badUrl("http://xn--b\u00fccher.example/x") // ACE prefix on a non-ASCII label
        goodUrl("http://b\u00fccher.example/x")
        goodUrl("http://xn--bcher-kva.example/x")
        goodUrl("http://\uD55C\uAD6D.example/x")
    }

    @Test
    fun longNonAsciiLabelIsRejectedWithoutEncodingItWhole() {
        // 18000 distinct CJK code points (54000 UTF-8 bytes, under the 57344-byte input limit, so the host check runs).
        // Encoding all of it costs distinct code points x label length (over 3e8 steps); a label can never be longer
        // than 63, so the check must stop long before that.
        val label = buildString { for (code in 0x4E00 until 0x4E00 + 18_000) append(code.toChar()) }
        val start =
            kotlin.time.TimeSource.Monotonic
                .markNow()
        badUrl("http://$label.example/x")
        val elapsed = start.elapsedNow()
        assertTrue(elapsed.inWholeMilliseconds < 1_000, "took $elapsed")
    }

    @Test
    fun bodyBase64RequiresPadding() {
        badRule(modify("""{"op":"replaceBody","body":{"encoding":"base64","data":"QUI"}}"""))
        badRule(modify("""{"op":"replaceBody","body":{"encoding":"base64","data":"QQ"}}"""))
        assertContentEquals(byteArrayOf(65, 66), BodyDecoder.decode(obj("""{"encoding":"base64","data":"QUI="}""")))
        assertContentEquals(byteArrayOf(65), BodyDecoder.decode(obj("""{"encoding":"base64","data":"QQ=="}""")))
    }

    @Test
    fun badMethod() {
        badResume(resume(""""request":{"method":"get"}"""))
        badResume(resume(""""request":{"method":"G ET"}"""))
        badResume(resume(""""request":{"method":3}"""))
    }

    @Test
    fun resumeBadHeadersAndStatus() {
        badResume(resume(""""request":{"headers":[{"name":"A B","value":"v"}]}"""))
        badResume(resume(""""response":{"status":1000}"""), resPaused)
        badResume(resume(""""response":{"body":{"encoding":"base64","data":"@@"}}"""), resPaused)
    }

    private val contractRulesSet =
        listOf(
            """{
  "rule": {
    "id": "3c2b1a09-8f7e-4d6c-9b5a-4f3e2d1c0b9a",
    "name": "유저 등급 VIP로",
    "enabled": true,
    "match": { "method": "GET", "url": { "type": "glob", "value": "https://api.example.com/users/*" } },
    "action": {
      "type": "modify",
      "target": "response",
      "operations": [
        { "op": "setStatus", "value": 200 },
        { "op": "setHeader", "name": "Cache-Control", "value": "no-store" },
        { "op": "patchJson", "patch": [{ "op": "replace", "path": "/grade", "value": "VIP" }] }
      ]
    },
    "remaining": 1
  },
  "index": 0
}""",
            """{
  "rule": {
    "id": "6a0f3c5e-2b1d-4c8e-9f7a-1e2d3c4b5a69",
    "name": "프로필 목",
    "enabled": true,
    "match": { "method": "GET", "url": { "type": "glob", "value": "https://api.example.com/users/*/profile" } },
    "action": {
      "type": "mock",
      "response": {
        "status": 200,
        "headers": [{ "name": "Content-Type", "value": "application/json" }],
        "body": { "encoding": "utf8", "data": "{\"grade\":\"VIP\"}" }
      }
    }
  }
}""",
            """{
  "rule": {
    "id": "9b8a7c6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d",
    "enabled": true,
    "match": { "method": "POST", "url": { "type": "exact", "value": "https://api.example.com/orders" } },
    "action": { "type": "breakpoint", "target": "request" }
  }
}""",
        )

    private val contractResume =
        listOf(
            """{
  "interceptId": "c4d3e2f1-a0b9-4c8d-8e7f-6a5b4c3d2e1f",
  "action": "continue",
  "request": {
    "headers": [{ "name": "Content-Type", "value": "application/json" }],
    "body": { "encoding": "utf8", "data": "{\"itemId\":42,\"count\":3}" }
  }
}""",
            """{
  "interceptId": "e1f2a3b4-c5d6-4e7f-8a9b-0c1d2e3f4a5b",
  "action": "continue",
  "response": { "status": 503 }
}""",
            """{ "interceptId": "c4d3e2f1-a0b9-4c8d-8e7f-6a5b4c3d2e1f", "action": "abort" }""",
        )
}
