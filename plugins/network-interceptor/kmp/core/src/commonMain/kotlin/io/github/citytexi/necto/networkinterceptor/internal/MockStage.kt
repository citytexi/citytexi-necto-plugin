package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.InvalidInputException
import io.github.citytexi.necto.networkinterceptor.RequestDecision
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** Step 3: the first matching mock rule that gets a reservation answers without the server. */
internal class MockStage(
    private val store: RuleStore,
    private val reports: CallReports,
) : Stage {
    override suspend fun run(call: CallState): StageResult =
        RuleActions.of(call, "mock", null).firstNotNullOfOrNull { tryMock(call, it) } ?: StageResult.Next

    /** The mock answer of [rule] when it can be used and gets a reservation; null to try the next rule. */
    private fun tryMock(
        call: CallState,
        rule: StoredRule,
    ): StageResult.Respond? {
        val decision = mockOrRecordError(rule) ?: return null
        return store.reserve(rule.id)?.let { reservation ->
            store.consume(reservation)
            reports.markHit(call)
            call.mockBytes = decision.bytes
            StageResult.Respond(decision)
        }
    }

    private fun mockOrRecordError(rule: StoredRule): RequestDecision.Respond? =
        try {
            mockResponse(rule)
        } catch (e: InvalidInputException) {
            store.recordError(rule.id, "unsupportedAction", "mock response cannot be used: ${e.message}")
            null
        }

    private fun mockResponse(rule: StoredRule): RequestDecision.Respond {
        val response = responseObject(rule)
        val status = status(response)
        val headers = response["headers"]?.let { CallJson.parseHeaders(it) } ?: emptyList()
        val bytes = response["body"]?.let { Validator.decodeBody(bodyObject(it)) }
        return RequestDecision.Respond(status, headers, bytes)
    }

    private fun responseObject(rule: StoredRule): JsonObject =
        RuleActions.action(rule)?.get("response") as? JsonObject ?: throw InvalidInputException("no response object")

    private fun status(response: JsonObject): Int =
        (response["status"] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
            ?: throw InvalidInputException("status is not an integer")

    private fun bodyObject(body: JsonElement): JsonObject = body as? JsonObject ?: throw InvalidInputException("body is not an object")
}
