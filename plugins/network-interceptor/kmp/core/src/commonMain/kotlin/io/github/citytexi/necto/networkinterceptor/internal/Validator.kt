package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.INPUT_BYTE_LIMIT
import io.github.citytexi.necto.networkinterceptor.internal.HttpFieldRules.checkHeaders
import io.github.citytexi.necto.networkinterceptor.internal.HttpFieldRules.checkMethod
import io.github.citytexi.necto.networkinterceptor.internal.HttpFieldRules.checkStatus
import io.github.citytexi.necto.networkinterceptor.internal.JsonFields.array
import io.github.citytexi.necto.networkinterceptor.internal.JsonFields.fail
import io.github.citytexi.necto.networkinterceptor.internal.JsonFields.obj
import io.github.citytexi.necto.networkinterceptor.internal.JsonFields.onlyKeys
import io.github.citytexi.necto.networkinterceptor.internal.JsonFields.requireKey
import io.github.citytexi.necto.networkinterceptor.internal.JsonFields.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Contract section 9: checks the schema validator of Necto cannot do, plus type safety for later code. */
internal object Validator {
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
        if (request != null) checkEdit(request, "request", paused.requestBodyEditable)
        if (response != null) checkEdit(response, "response", paused.responseBodyEditable)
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
                ops.forEachIndexed { i, op ->
                    OperationRules.checkOperation(obj(op, "action.operations[$i]"), target, "action.operations[$i]")
                }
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
        response["body"]?.let { BodyDecoder.decode(obj(it, "action.response.body")) }
    }

    /**
     * The fields of a resume edit, in order: `method` and `url` (request) or `status` (response), then `headers` and
     * `body`. [side] is `request` or `response` and prefixes every field name in a failure.
     */
    private fun checkEdit(
        edit: JsonObject,
        side: String,
        bodyEditable: Boolean,
    ) {
        if (side == "request") {
            if (edit.containsKey("method")) checkMethod(str(edit["method"], "request.method"), "request.method", maxLength = null)
            if (edit.containsKey("url") && !HttpUrlSyntax.isAbsoluteHttpUrl(str(edit["url"], "request.url"))) {
                fail("request.url must be an absolute http or https URL")
            }
        } else if (edit.containsKey("status")) {
            checkStatus(edit["status"], "response.status")
        }
        edit["headers"]?.let { checkHeaders(it, "$side.headers") }
        edit["body"]?.let { checkEditedBody(it, "$side.body", bodyEditable) }
    }

    private fun checkEditedBody(
        element: JsonElement,
        where: String,
        editable: Boolean,
    ) {
        if (!editable) fail("$where cannot be edited: the paused body is truncated or unavailable")
        BodyDecoder.decode(obj(element, where))
    }
}
