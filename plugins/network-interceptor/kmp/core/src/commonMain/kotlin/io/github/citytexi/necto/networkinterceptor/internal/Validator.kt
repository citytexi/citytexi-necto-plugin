package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.BODY_CAPTURE_LIMIT
import io.github.citytexi.necto.networkinterceptor.INPUT_BYTE_LIMIT
import io.github.citytexi.necto.networkinterceptor.InvalidInputException
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What the validator needs to know about a paused intercept (contract section 7). */
internal class PausedSnapshot(
    val target: String,
    val requestBodyEditable: Boolean,
    val responseBodyEditable: Boolean,
)

/** Contract section 9: checks the schema validator of Necto cannot do, plus type safety for later code. */
internal object Validator {
    private const val TOKEN_SYMBOLS = "!#$%&'*+-.^_`|~"

    fun serializedByteCount(element: JsonElement): Int =
        Json.encodeToString(JsonElement.serializer(), element).encodeToByteArray().size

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

    fun checkResume(input: JsonObject, paused: PausedSnapshot) {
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
        val bytes = when (encoding) {
            "utf8" -> data.encodeToByteArray()
            "base64" -> try {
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

    private fun checkOperation(op: JsonObject, target: String, where: String) {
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

    private fun checkPatchOp(p: JsonObject, where: String) {
        onlyKeys(p, setOf("op", "path", "from", "value"), where)
        val op = str(p["op"], "$where.op")
        val needsFrom = op == "move" || op == "copy"
        val needsValue = op == "add" || op == "replace" || op == "test"
        if (op !in setOf("add", "remove", "replace", "move", "copy", "test")) fail("$where: unknown patch op $op")
        checkPointer(str(requireKey(p, "path", "patch $op"), "$where.path"), "$where.path")
        if (needsFrom) checkPointer(str(requireKey(p, "from", "patch $op"), "$where.from"), "$where.from")
        else if (p.containsKey("from")) fail("$where: from is only allowed on move and copy")
        if (needsValue) requireKey(p, "value", "patch $op")
        else if (p.containsKey("value")) fail("$where: value is only allowed on add, replace and test")
    }

    private fun checkPointer(s: String, where: String) {
        if (s.isEmpty()) return
        if (s[0] != '/') fail("$where is not a JSON Pointer: $s")
        var i = 0
        while (i < s.length) {
            if (s[i] == '~' && (i + 1 >= s.length || (s[i + 1] != '0' && s[i + 1] != '1'))) fail("$where has a bad ~ escape: $s")
            i++
        }
    }

    private fun checkHeaders(element: JsonElement, where: String) {
        array(element, where).forEachIndexed { i, h ->
            val header = obj(h, "$where[$i]")
            checkHeaderName(str(header["name"], "$where[$i].name"), "$where[$i].name")
            checkHeaderValue(str(header["value"], "$where[$i].value"), "$where[$i].value")
        }
    }

    private fun checkHeaderName(name: String, where: String) {
        if (name.isEmpty()) fail("$where must not be empty")
        if (!name.all { isTokenChar(it) }) fail("$where is not an RFC 9110 token: $name")
    }

    private fun checkHeaderValue(value: String, where: String) {
        if (!value.all { it == ' ' || it == '\t' || it in '!'..'~' }) fail("$where has a character that is not allowed in a header value")
    }

    private fun checkMethod(method: String, where: String, maxLength: Int?) {
        if (method.isEmpty() || (maxLength != null && method.length > maxLength)) fail("$where has a bad length")
        if (!method.all { it in 'A'..'Z' || it in '0'..'9' || it in TOKEN_SYMBOLS }) fail("$where must be an upper case RFC 9110 token: $method")
    }

    private fun isTokenChar(c: Char): Boolean =
        c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in TOKEN_SYMBOLS

    private fun checkStatus(element: JsonElement?, where: String) {
        val p = element as? JsonPrimitive
        val n = if (p != null && !p.isString) p.content.toLongOrNull() else null
        if (n == null || n < 100 || n > 999) fail("$where must be an integer from 100 to 999")
    }

    private fun checkEditedBody(element: JsonElement, where: String, editable: Boolean) {
        if (!editable) fail("$where cannot be edited: the paused body is truncated or unavailable")
        decodeBody(obj(element, where))
    }

    /**
     * An absolute http or https URL whose authority every HTTP client adapter parses the same way (contract
     * section 9 "파싱되는 절대 http·https URL"): RFC 3986 authority characters only, at most one `@`, a non-empty host
     * (a bracketed IP literal or a reg-name), and a port that is empty or a number from 1 to 65535. Port 0 is
     * refused because Ktor reads it as "not set" and would send the call to the scheme's default port instead.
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
        // RFC 3986 section 3.2.3: an empty port means the scheme's default port.
        if (port.isNullOrEmpty()) return true
        if (!port.all { it in '0'..'9' }) return false
        val number = port.trimStart('0').let { if (it.length > 5) return false else it.toIntOrNull() ?: 0 }
        return number in 1..65535
    }

    /** RFC 3986 authority characters: unreserved, pct-encoded, sub-delims, `:`, `@`, `[`, `]`; non-ASCII host names pass. */
    private fun isAuthorityChar(c: Char): Boolean =
        c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "-._~%!$&'()*+,;=:@[]" || c.code >= 0x80

    private fun onlyKeys(o: JsonObject, allowed: Set<String>, where: String) {
        val extra = o.keys.firstOrNull { it !in allowed }
        if (extra != null) fail("$where: field not allowed here: $extra")
    }

    private fun requireKey(o: JsonObject, key: String, what: String): JsonElement =
        o[key] ?: fail("$what requires $key")

    private fun obj(e: JsonElement?, where: String): JsonObject = e as? JsonObject ?: fail("$where must be an object")

    private fun array(e: JsonElement?, where: String): JsonArray = e as? JsonArray ?: fail("$where must be an array")

    private fun str(e: JsonElement?, where: String): String {
        val p = e as? JsonPrimitive
        if (p == null || !p.isString) fail("$where must be a string")
        return p.content
    }

    private fun fail(message: String): Nothing = throw InvalidInputException(message)
}
