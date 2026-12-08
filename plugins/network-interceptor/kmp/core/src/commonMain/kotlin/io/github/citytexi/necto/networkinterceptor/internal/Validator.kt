package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.BODY_CAPTURE_LIMIT
import io.github.citytexi.necto.networkinterceptor.INPUT_BYTE_LIMIT
import io.github.citytexi.necto.networkinterceptor.InvalidInputException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/** What the validator needs to know about a paused intercept (contract section 7). */
internal class PausedSnapshot(
    val target: String,
    val requestBodyEditable: Boolean,
    val responseBodyEditable: Boolean,
)

/** Contract section 9: checks the schema validator of Necto cannot do, plus type safety for later code. */
internal object Validator {
    private const val TOKEN_SYMBOLS = "!#$%&'*+-.^_`|~"

    fun serializedByteCount(element: JsonElement): Int = Json.encodeToString(JsonElement.serializer(), element).encodeToByteArray().size

    fun checkRulesSet(input: JsonObject) {
        checkSize(input)
        val rule = obj(input["rule"], "rule")
        val match = obj(rule["match"], "rule.match")
        if (match.containsKey("method")) checkMethod(str(match["method"], "rule.match.method"), "rule.match.method", maxLength = 32)
        val url = obj(match["url"], "rule.match.url")
        val type = str(url["type"], "rule.match.url.type")
        val value = str(url["value"], "rule.match.url.value")
        if (type == "glob" && !Glob.isValid(value)) fail("rule.match.url.value is an invalid glob (ends with a backslash)")
        checkAction(obj(rule["action"], "rule.action"))
    }

    /** The `intercepts.resume` checks that need no paused intercept: size, `interceptId`, `action`. */
    fun checkResumeEnvelope(input: JsonObject) {
        checkSize(input)
        str(input["interceptId"], "interceptId")
        val action = str(input["action"], "action")
        if (action != "continue" && action != "abort") fail("action must be continue or abort: $action")
    }

    fun checkResume(
        input: JsonObject,
        paused: PausedSnapshot,
    ) {
        checkSize(input)
        val action = str(input["action"], "action")
        val request = input["request"]?.let { obj(it, "request") }
        val response = input["response"]?.let { obj(it, "response") }
        if (action == "abort") {
            if (request != null || response != null) fail("abort must not carry request or response edits")
            return
        }
        if (request != null && paused.target != "request") fail("request edit sent but the intercept is paused on ${paused.target}")
        if (response != null && paused.target != "response") fail("response edit sent but the intercept is paused on ${paused.target}")
        if (request != null) {
            if (request.containsKey("method")) checkMethod(str(request["method"], "request.method"), "request.method", maxLength = null)
            if (request.containsKey("url")) {
                val url = str(request["url"], "request.url")
                if (!isAbsoluteHttpUrl(url)) fail("request.url must be an absolute http or https URL")
            }
            request["headers"]?.let { checkHeaders(it, "request.headers") }
            request["body"]?.let { checkEditedBody(it, "request.body", paused.requestBodyEditable) }
        }
        if (response != null) {
            if (response.containsKey("status")) checkStatus(response["status"], "response.status")
            response["headers"]?.let { checkHeaders(it, "response.headers") }
            response["body"]?.let { checkEditedBody(it, "response.body", paused.responseBodyEditable) }
        }
    }

    /** Decodes a Body object to its bytes; enforces encoding match and the 524288 byte cap. */
    @OptIn(ExperimentalEncodingApi::class)
    fun decodeBody(body: JsonObject): ByteArray {
        val encoding = str(body["encoding"], "body.encoding")
        val data = str(body["data"], "body.data")
        val bytes =
            when (encoding) {
                "utf8" -> data.encodeToByteArray()
                "base64" ->
                    try {
                        Base64.Default.decode(data)
                    } catch (e: IllegalArgumentException) {
                        fail("body.data is not valid base64")
                    }
                else -> fail("body.encoding must be utf8 or base64")
            }
        if (bytes.size > BODY_CAPTURE_LIMIT) fail("body is ${bytes.size} bytes after decoding, over the $BODY_CAPTURE_LIMIT byte limit")
        return bytes
    }

    private fun checkSize(input: JsonObject) {
        val size = serializedByteCount(input)
        if (size > INPUT_BYTE_LIMIT) fail("input is $size bytes, over the $INPUT_BYTE_LIMIT byte limit")
    }

    private fun checkAction(action: JsonObject) {
        when (val type = str(action["type"], "action.type")) {
            "mock" -> {
                onlyKeys(action, setOf("type", "response"), "action")
                checkMock(obj(requireKey(action, "response", "mock action"), "action.response"))
            }
            "modify" -> {
                onlyKeys(action, setOf("type", "target", "operations"), "action")
                val target = str(requireKey(action, "target", "modify action"), "action.target")
                if (target != "request" && target != "response") fail("action.target must be request or response")
                val ops = array(requireKey(action, "operations", "modify action"), "action.operations")
                if (ops.isEmpty()) fail("action.operations must not be empty")
                ops.forEachIndexed { i, op -> checkOperation(obj(op, "action.operations[$i]"), target, "action.operations[$i]") }
            }
            "breakpoint" -> {
                onlyKeys(action, setOf("type", "target"), "action")
                val target = str(requireKey(action, "target", "breakpoint action"), "action.target")
                if (target != "request" && target != "response") fail("action.target must be request or response")
            }
            else -> fail("unknown action.type: $type")
        }
    }

    private fun checkMock(response: JsonObject) {
        onlyKeys(response, setOf("status", "headers", "body"), "action.response")
        checkStatus(requireKey(response, "status", "mock response"), "action.response.status")
        response["headers"]?.let { checkHeaders(it, "action.response.headers") }
        response["body"]?.let { decodeBody(obj(it, "action.response.body")) }
    }

    private fun checkOperation(
        op: JsonObject,
        target: String,
        where: String,
    ) {
        when (val name = str(op["op"], "$where.op")) {
            "setStatus" -> {
                onlyKeys(op, setOf("op", "value"), where)
                if (target == "request") fail("$where: setStatus applies to the response only")
                checkStatus(requireKey(op, "value", "setStatus"), "$where.value")
            }
            "setHeader" -> {
                onlyKeys(op, setOf("op", "name", "value"), where)
                checkHeaderName(str(requireKey(op, "name", "setHeader"), "$where.name"), "$where.name")
                checkHeaderValue(str(requireKey(op, "value", "setHeader"), "$where.value"), "$where.value")
            }
            "removeHeader" -> {
                onlyKeys(op, setOf("op", "name"), where)
                str(requireKey(op, "name", "removeHeader"), "$where.name")
            }
            "replaceBody" -> {
                onlyKeys(op, setOf("op", "body"), where)
                decodeBody(obj(requireKey(op, "body", "replaceBody"), "$where.body"))
            }
            "patchJson" -> {
                onlyKeys(op, setOf("op", "patch"), where)
                val patch = array(requireKey(op, "patch", "patchJson"), "$where.patch")
                patch.forEachIndexed { i, p -> checkPatchOp(obj(p, "$where.patch[$i]"), "$where.patch[$i]") }
            }
            else -> fail("$where: unknown op $name")
        }
    }

    private fun checkPatchOp(
        p: JsonObject,
        where: String,
    ) {
        onlyKeys(p, setOf("op", "path", "from", "value"), where)
        val op = str(p["op"], "$where.op")
        val needsFrom = op == "move" || op == "copy"
        val needsValue = op == "add" || op == "replace" || op == "test"
        if (op !in setOf("add", "remove", "replace", "move", "copy", "test")) fail("$where: unknown patch op $op")
        checkPointer(str(requireKey(p, "path", "patch $op"), "$where.path"), "$where.path")
        if (needsFrom) {
            checkPointer(str(requireKey(p, "from", "patch $op"), "$where.from"), "$where.from")
        } else if (p.containsKey("from")) {
            fail("$where: from is only allowed on move and copy")
        }
        if (needsValue) {
            requireKey(p, "value", "patch $op")
        } else if (p.containsKey("value")) {
            fail("$where: value is only allowed on add, replace and test")
        }
    }

    private fun checkPointer(
        s: String,
        where: String,
    ) {
        if (s.isEmpty()) return
        if (s[0] != '/') fail("$where is not a JSON Pointer: $s")
        var i = 0
        while (i < s.length) {
            if (s[i] == '~' && (i + 1 >= s.length || (s[i + 1] != '0' && s[i + 1] != '1'))) fail("$where has a bad ~ escape: $s")
            i++
        }
    }

    private fun checkHeaders(
        element: JsonElement,
        where: String,
    ) {
        array(element, where).forEachIndexed { i, h ->
            val header = obj(h, "$where[$i]")
            checkHeaderName(str(header["name"], "$where[$i].name"), "$where[$i].name")
            checkHeaderValue(str(header["value"], "$where[$i].value"), "$where[$i].value")
        }
    }

    private fun checkHeaderName(
        name: String,
        where: String,
    ) {
        if (name.isEmpty()) fail("$where must not be empty")
        if (!name.all { isTokenChar(it) }) fail("$where is not an RFC 9110 token: $name")
    }

    private fun checkHeaderValue(
        value: String,
        where: String,
    ) {
        if (!value.all { it == ' ' || it == '\t' || it in '!'..'~' }) fail("$where has a character that is not allowed in a header value")
    }

    private fun checkMethod(
        method: String,
        where: String,
        maxLength: Int?,
    ) {
        if (method.isEmpty() || (maxLength != null && method.length > maxLength)) fail("$where has a bad length")
        if (!method.all { it in 'A'..'Z' || it in '0'..'9' || it in TOKEN_SYMBOLS }) {
            fail(
                "$where must be an upper case RFC 9110 token: $method",
            )
        }
    }

    private fun isTokenChar(c: Char): Boolean = c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in TOKEN_SYMBOLS

    private fun checkStatus(
        element: JsonElement?,
        where: String,
    ) {
        val p = element as? JsonPrimitive
        val n = if (p != null && !p.isString) p.content.toLongOrNull() else null
        if (n == null || n < 100 || n > 999) fail("$where must be an integer from 100 to 999")
    }

    private fun checkEditedBody(
        element: JsonElement,
        where: String,
        editable: Boolean,
    ) {
        if (!editable) fail("$where cannot be edited: the paused body is truncated or unavailable")
        decodeBody(obj(element, where))
    }

    /**
     * An absolute http or https URL whose authority the HTTP client adapters parse the same way (contract section 9
     * "파싱되는 절대 http·https URL"). Checked:
     * - RFC 3986 authority characters only (non-ASCII allowed for IDN hosts), at most one `@`, no `[`/`]` in userinfo.
     * - A port that is empty or a number from 1 to 65535. Port 0 is refused because Ktor reads it as "not set" and
     *   would send the call to the scheme's default port instead.
     * - A bracketed host must be an IPv6 address in RFC 4291 text form (no zone ID, no IPvFuture).
     * - Any other host is percent-decoded first (every `%` must start a `%HH` escape and the bytes must be UTF-8),
     *   and the result must be an IDN host name: only unreserved, sub-delims or non-ASCII characters, no empty label
     *   (one trailing dot is allowed), each label at most 63 characters in its ASCII form (punycode for non-ASCII
     *   labels), the whole name at most 253, no code points that IDNA nameprep prohibits, and no `xn--` prefix on a
     *   non-ASCII label.
     *
     * Not checked, because pure common Kotlin has no Unicode tables for it: the full nameprep mapping and
     * normalization, unassigned code points, and the IDNA bidi rule. A client may still refuse such a host; the
     * adapter has to turn that into a call failure.
     */
    private fun isAbsoluteHttpUrl(url: String): Boolean {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd < 0) return false
        val scheme = url.substring(0, schemeEnd).lowercase()
        if (scheme != "http" && scheme != "https") return false
        if (url.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7f }) return false
        val rest = url.substring(schemeEnd + 3)
        val authority = rest.takeWhile { it != '/' && it != '?' && it != '#' }
        if (!authority.all { isAuthorityChar(it) }) return false
        val at = authority.indexOf('@')
        if (at != authority.lastIndexOf('@')) return false
        val userInfo = if (at >= 0) authority.substring(0, at) else ""
        if ('[' in userInfo || ']' in userInfo) return false
        val hostPort = authority.substring(at + 1)
        val host: String
        val port: String?
        if (hostPort.startsWith('[')) {
            val close = hostPort.indexOf(']')
            if (close < 0) return false
            host = hostPort.substring(1, close)
            val after = hostPort.substring(close + 1)
            if (after.isNotEmpty() && !after.startsWith(':')) return false
            port = if (after.isEmpty()) null else after.substring(1)
        } else {
            if ('[' in hostPort || ']' in hostPort) return false
            val colon = hostPort.indexOf(':')
            host = if (colon >= 0) hostPort.substring(0, colon) else hostPort
            port = if (colon >= 0) hostPort.substring(colon + 1) else null
        }
        if (host.isEmpty() || '[' in host || ']' in host) return false
        val hostValid = if (hostPort.startsWith('[')) isIpv6Literal(host) else isIdnHost(host)
        if (!hostValid) return false
        // RFC 3986 section 3.2.3: an empty port means the scheme's default port.
        if (port.isNullOrEmpty()) return true
        if (!port.all { it in '0'..'9' }) return false
        val number = port.trimStart('0').let { if (it.length > 5) return false else it.toIntOrNull() ?: 0 }
        return number in 1..65535
    }

    /** RFC 4291 section 2.2 text form: up to 8 groups of 1-4 hex digits, one `::`, an optional dotted IPv4 tail. */
    private fun isIpv6Literal(text: String): Boolean {
        val doubleColon = text.indexOf("::")
        if (doubleColon >= 0 && text.indexOf("::", doubleColon + 1) >= 0) return false
        val head = if (doubleColon >= 0) text.substring(0, doubleColon) else text
        val tail = if (doubleColon >= 0) text.substring(doubleColon + 2) else ""
        val headGroups = if (head.isEmpty()) emptyList() else head.split(':')
        val tailGroups = if (tail.isEmpty()) emptyList() else tail.split(':')
        val all = headGroups + tailGroups
        var count = 0
        all.forEachIndexed { i, group ->
            val last = i == all.lastIndex
            if (last && '.' in group) {
                if (!isIpv4(group)) return false
                count += 2
            } else {
                if (group.length !in 1..4 || !group.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return false
                count++
            }
        }
        return if (doubleColon >= 0) count <= 7 else count == 8
    }

    private fun isIpv4(text: String): Boolean {
        val parts = text.split('.')
        return parts.size == 4 && parts.all { p -> p.length in 1..3 && p.all { it in '0'..'9' } && p.toInt() <= 255 }
    }

    /** See [isAbsoluteHttpUrl]: a reg-name host, percent-decoded, checked as an IDN host name. */
    private fun isIdnHost(raw: String): Boolean {
        val host = percentDecodeUtf8(raw) ?: return false
        // IDNA separators: full stop and the ideographic, fullwidth and halfwidth full stops.
        val labels = host.split('.', '\u3002', '\uFF0E', '\uFF61').let { if (it.size > 1 && it.last().isEmpty()) it.dropLast(1) else it }
        var total = labels.size - 1
        for (label in labels) {
            if (label.isEmpty()) return false
            var ascii = true
            var i = 0
            while (i < label.length) {
                val c = label[i]
                val code: Int
                if (c.isHighSurrogate() && i + 1 < label.length && label[i + 1].isLowSurrogate()) {
                    code = 0x10000 + ((c.code - 0xD800) shl 10) + (label[i + 1].code - 0xDC00)
                    i += 2
                } else {
                    code = c.code
                    i++
                }
                if (code < 0x80) {
                    if (!isRegNameAscii(code.toChar())) return false
                } else {
                    ascii = false
                    if (isNameprepProhibited(code)) return false
                }
            }
            val asciiLength =
                if (ascii) {
                    label.length
                } else {
                    if (label.startsWith("xn--", ignoreCase = true)) return false
                    4 + (punycodeLength(label.lowercase(), limit = 63 - 4) ?: return false)
                }
            if (asciiLength > 63) return false
            total += asciiLength
        }
        return total <= 253
    }

    private fun isRegNameAscii(c: Char): Boolean = c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "-._~!$&'()*+,;="

    /** `%HH` escapes decoded as UTF-8; null when an escape is malformed or the bytes are not UTF-8. */
    private fun percentDecodeUtf8(text: String): String? {
        if ('%' !in text) return text
        val bytes = ArrayList<Byte>()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '%') {
                if (i + 2 >= text.length) return null
                val hex = text.substring(i + 1, i + 3)
                // Explicit ASCII check: toIntOrNull(16) alone also takes a sign and, on the JVM, non-ASCII digits.
                if (!hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
                bytes.add(hex.toInt(16).toByte())
                i += 3
            } else {
                bytes.addAll(text.substring(i, i + 1).encodeToByteArray().toList())
                i++
            }
        }
        return try {
            bytes.toByteArray().decodeToString(throwOnInvalidSequence = true)
        } catch (e: CharacterCodingException) {
            null
        }
    }

    /**
     * RFC 3491 (nameprep) prohibited output (RFC 3454 tables C.1.2 to C.9) and lone surrogates. ASCII is checked
     * separately.
     */
    private fun isNameprepProhibited(code: Int): Boolean =
        code in 0xD800..0xDFFF ||
            // surrogate (C.5): a lone one is left after decoding pairs
            code in 0x80..0x9F ||
            code == 0xA0 ||
            code == 0x1680 ||
            code in 0x2000..0x200F ||
            // C.1.2, C.2.2, C.8
            code in 0x2028..0x202F ||
            code == 0x205F ||
            code == 0x3000 ||
            // C.1.2, C.2.2, C.8
            code == 0x06DD ||
            code == 0x070F ||
            code == 0x180E ||
            code in 0x2060..0x2063 ||
            // C.2.2
            code in 0x206A..0x206F ||
            code == 0xFEFF ||
            code in 0xFFF9..0xFFFD ||
            // C.2.2, C.6, C.8
            code in 0x1D173..0x1D17A ||
            // C.2.2
            code in 0xE000..0xF8FF ||
            code in 0xF0000..0xFFFFD ||
            code in 0x100000..0x10FFFD ||
            // C.3
            code in 0xFDD0..0xFDEF ||
            (code and 0xFFFE) == 0xFFFE ||
            // C.4
            code in 0x2FF0..0x2FFB ||
            code == 0x0340 ||
            code == 0x0341 ||
            // C.7, C.8
            code == 0xE0001 ||
            code in 0xE0020..0xE007F // C.9

    /** The number of code points in this string, or `null` as soon as it is more than [max]. */
    private fun String.codePointCountAtMost(max: Int): Int? {
        var count = 0
        var i = 0
        while (i < length) {
            i += if (this[i].isHighSurrogate() && i + 1 < length && this[i + 1].isLowSurrogate()) 2 else 1
            if (++count > max) return null
        }
        return count
    }

    /**
     * Length of the RFC 3492 punycode encoding of [label] (without the `xn--` prefix), or `null` when it is longer
     * than [limit] or overflows. Stops as soon as the length passes [limit]: a full encoding costs distinct code points
     * x label length, and a label from the panel can hold thousands of code points.
     */
    private fun punycodeLength(
        label: String,
        limit: Int,
    ): Int? {
        // Every code point adds at least one output character, so a label with more code points cannot fit.
        if (label.codePointCountAtMost(limit) == null) return null
        val input = ArrayList<Int>()
        var i = 0
        while (i < label.length) {
            val c = label[i]
            if (c.isHighSurrogate() && i + 1 < label.length && label[i + 1].isLowSurrogate()) {
                input.add(0x10000 + ((c.code - 0xD800) shl 10) + (label[i + 1].code - 0xDC00))
                i += 2
            } else {
                input.add(c.code)
                i++
            }
        }
        val basic = input.count { it < 0x80 }
        var length = if (basic > 0) basic + 1 else 0
        if (length > limit) return null
        var n = 128
        var delta = 0L
        var bias = 72
        var handled = basic
        while (handled < input.size) {
            val m = input.filter { it >= n }.min()
            delta += (m - n).toLong() * (handled + 1)
            if (delta > Int.MAX_VALUE) return null
            n = m
            for (code in input) {
                if (code < n) delta++
                if (code == n) {
                    var q = delta
                    var k = 36
                    while (true) {
                        val t =
                            if (k <= bias) {
                                1
                            } else if (k >= bias + 26) {
                                26
                            } else {
                                k - bias
                            }
                        if (q < t) break
                        if (++length > limit) return null
                        q = (q - t) / (36 - t)
                        k += 36
                    }
                    if (++length > limit) return null
                    bias = punycodeAdapt(delta, handled + 1, handled == basic)
                    delta = 0
                    handled++
                }
            }
            delta++
            n++
        }
        return length
    }

    private fun punycodeAdapt(
        deltaIn: Long,
        numPoints: Int,
        first: Boolean,
    ): Int {
        var delta = if (first) deltaIn / 700 else deltaIn / 2
        delta += delta / numPoints
        var k = 0
        while (delta > ((36 - 1) * 26) / 2) {
            delta /= 36 - 1
            k += 36
        }
        return (k + (36 * delta) / (delta + 38)).toInt()
    }

    /** RFC 3986 authority characters: unreserved, pct-encoded, sub-delims, `:`, `@`, `[`, `]`; non-ASCII host names pass. */
    private fun isAuthorityChar(c: Char): Boolean =
        c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "-._~%!$&'()*+,;=:@[]" || c.code >= 0x80

    private fun onlyKeys(
        o: JsonObject,
        allowed: Set<String>,
        where: String,
    ) {
        val extra = o.keys.firstOrNull { it !in allowed }
        if (extra != null) fail("$where: field not allowed here: $extra")
    }

    private fun requireKey(
        o: JsonObject,
        key: String,
        what: String,
    ): JsonElement = o[key] ?: fail("$what requires $key")

    private fun obj(
        e: JsonElement?,
        where: String,
    ): JsonObject = e as? JsonObject ?: fail("$where must be an object")

    private fun array(
        e: JsonElement?,
        where: String,
    ): JsonArray = e as? JsonArray ?: fail("$where must be an array")

    private fun str(
        e: JsonElement?,
        where: String,
    ): String {
        val p = e as? JsonPrimitive
        if (p == null || !p.isString) fail("$where must be a string")
        return p.content
    }

    private fun fail(message: String): Nothing = throw InvalidInputException(message)
}
