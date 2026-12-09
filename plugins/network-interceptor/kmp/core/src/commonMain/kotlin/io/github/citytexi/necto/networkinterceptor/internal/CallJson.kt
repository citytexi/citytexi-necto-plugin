package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.Header
import io.github.citytexi.necto.networkinterceptor.InvalidInputException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** Turns a call's values into the event JSON and applies the panel's edits back (contract sections 4, 7). */
internal object CallJson {
    fun request(call: CallState): JsonObject {
        val map = LinkedHashMap<String, JsonElement>()
        map["method"] = JsonPrimitive(call.method)
        map["url"] = JsonPrimitive(call.url)
        map["headers"] = headers(call.request.message.headers)
        call.request.putBody(map)
        return JsonObject(map)
    }

    fun response(side: Side): JsonObject {
        val map = LinkedHashMap<String, JsonElement>()
        map["status"] = JsonPrimitive(side.message.status)
        map["headers"] = headers(side.message.headers)
        side.putBody(map)
        return JsonObject(map)
    }

    fun headers(headers: List<Header>): JsonArray =
        JsonArray(
            headers.map { JsonObject(mapOf("name" to JsonPrimitive(it.name), "value" to JsonPrimitive(it.value))) },
        )

    fun parseHeaders(element: JsonElement): List<Header> {
        val array = element as? JsonArray ?: throw InvalidInputException("headers is not an array")
        return array.map { h ->
            val o = h as? JsonObject ?: throw InvalidInputException("header is not an object")
            val name = stringField(o, "name", "header name is not a string")
            val value = stringField(o, "value", "header value is not a string")
            Header {
                this.name = name
                this.value = value
            }
        }
    }

    /** Applies a validated `RequestEdit` (contract section 7): omitted fields keep the paused value. */
    fun applyRequestEdit(
        call: CallState,
        edit: JsonObject,
    ) {
        (edit["method"] as? JsonPrimitive)?.let { call.method = it.content }
        (edit["url"] as? JsonPrimitive)?.let { call.url = it.content }
        edit["headers"]?.let { call.request.message.headers = parseHeaders(it) }
        (edit["body"] as? JsonObject)?.let { call.request.message.body = BodyState.Bytes(Validator.decodeBody(it), isTruncated = false) }
    }

    fun applyResponseEdit(
        side: Side,
        edit: JsonObject,
    ) {
        (edit["status"] as? JsonPrimitive)?.intOrNull?.let { side.message.status = it }
        edit["headers"]?.let { side.message.headers = parseHeaders(it) }
        (edit["body"] as? JsonObject)?.let { side.message.body = BodyState.Bytes(Validator.decodeBody(it), isTruncated = false) }
    }

    private fun stringField(
        o: JsonObject,
        key: String,
        message: String,
    ): String = (o[key] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw InvalidInputException(message)
}
