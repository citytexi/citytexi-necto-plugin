package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.internal.HttpFieldRules.checkHeaderName
import io.github.citytexi.necto.networkinterceptor.internal.HttpFieldRules.checkHeaderValue
import io.github.citytexi.necto.networkinterceptor.internal.HttpFieldRules.checkStatus
import io.github.citytexi.necto.networkinterceptor.internal.JsonFields.array
import io.github.citytexi.necto.networkinterceptor.internal.JsonFields.fail
import io.github.citytexi.necto.networkinterceptor.internal.JsonFields.obj
import io.github.citytexi.necto.networkinterceptor.internal.JsonFields.onlyKeys
import io.github.citytexi.necto.networkinterceptor.internal.JsonFields.requireKey
import io.github.citytexi.necto.networkinterceptor.internal.JsonFields.str
import kotlinx.serialization.json.JsonObject

/** Checks of the `operations` of a modify action, including JSON Patch operations and their pointers. */
internal object OperationRules {
    fun checkOperation(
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
                Validator.decodeBody(obj(requireKey(op, "body", "replaceBody"), "$where.body"))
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
            if (s[i] == '~' && !isEscapeDigitAt(s, i + 1)) fail("$where has a bad ~ escape: $s")
            i++
        }
    }

    /** RFC 6901: `~` must be followed by `0` or `1`. */
    private fun isEscapeDigitAt(
        s: String,
        index: Int,
    ): Boolean = index < s.length && (s[index] == '0' || s[index] == '1')
}
