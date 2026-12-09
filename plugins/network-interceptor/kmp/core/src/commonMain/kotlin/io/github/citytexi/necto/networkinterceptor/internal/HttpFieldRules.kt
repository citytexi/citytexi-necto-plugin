package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.internal.JsonFields.array
import io.github.citytexi.necto.networkinterceptor.internal.JsonFields.fail
import io.github.citytexi.necto.networkinterceptor.internal.JsonFields.obj
import io.github.citytexi.necto.networkinterceptor.internal.JsonFields.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/** Checks of HTTP message fields (method, headers, status) in panel input. */
internal object HttpFieldRules {
    private const val TOKEN_SYMBOLS = "!#$%&'*+-.^_`|~"

    /** Lowest and highest status code the input may carry (three digits). */
    private const val MIN_STATUS = 100
    private const val MAX_STATUS = 999

    fun checkHeaders(
        element: JsonElement,
        where: String,
    ) {
        array(element, where).forEachIndexed { i, h ->
            val header = obj(h, "$where[$i]")
            checkHeaderName(str(header["name"], "$where[$i].name"), "$where[$i].name")
            checkHeaderValue(str(header["value"], "$where[$i].value"), "$where[$i].value")
        }
    }

    fun checkHeaderName(
        name: String,
        where: String,
    ) {
        if (name.isEmpty()) fail("$where must not be empty")
        if (!name.all { isTokenChar(it) }) fail("$where is not an RFC 9110 token: $name")
    }

    fun checkHeaderValue(
        value: String,
        where: String,
    ) {
        if (!value.all { it == ' ' || it == '\t' || it in '!'..'~' }) fail("$where has a character that is not allowed in a header value")
    }

    fun checkMethod(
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

    fun checkStatus(
        element: JsonElement?,
        where: String,
    ) {
        val p = element as? JsonPrimitive
        val n = if (p != null && !p.isString) p.content.toLongOrNull() else null
        if (n == null || n < MIN_STATUS || n > MAX_STATUS) fail("$where must be an integer from 100 to 999")
    }
}
