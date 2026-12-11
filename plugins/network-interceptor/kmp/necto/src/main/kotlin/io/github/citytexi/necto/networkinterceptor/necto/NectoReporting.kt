package io.github.citytexi.necto.networkinterceptor.necto

import im.toss.necto.plugins.NectoNetworkRecord
import io.github.citytexi.necto.networkinterceptor.CallReporter
import io.github.citytexi.necto.networkinterceptor.CapturedBody
import io.github.citytexi.necto.networkinterceptor.Header
import io.github.citytexi.necto.networkinterceptor.InterceptedCall

/**
 * Reports to both when both are given. Each reporter gets every call even when the other throws: after both ran,
 * the first failure is rethrown (a second failure is attached to it as suppressed), so the core logs it as usual.
 * When both throw the same exception object, it is rethrown alone: a throwable cannot suppress itself.
 */
internal fun combinedReporter(
    first: CallReporter?,
    second: CallReporter?,
): CallReporter? =
    when {
        first == null -> second
        second == null -> first
        else ->
            object : CallReporter {
                override fun report(call: InterceptedCall) {
                    val firstResult = runCatching { first.report(call) }
                    val secondResult = runCatching { second.report(call) }
                    firstResult.exceptionOrNull()?.let { failure ->
                        secondResult
                            .exceptionOrNull()
                            ?.takeIf { it !== failure }
                            ?.let(failure::addSuppressed)
                        throw failure
                    }
                    secondResult.getOrThrow()
                }
            }
    }

internal fun InterceptedCall.toNectoRecord(): NectoNetworkRecord =
    nectoRecord(
        id = id,
        request =
            NectoRequestFields(
                method = method,
                url = url,
                startedAtMilliseconds = startedAtMilliseconds,
                headers = requestHeaders,
                body = requestBody,
            ),
        response = NectoResponseFields(status = status, headers = responseHeaders, body = responseBody),
        outcome = NectoOutcomeFields(state, durationMilliseconds, errorSummary),
    )

/** The mapping behind [toNectoRecord], field by field ([InterceptedCall] is created only by the core). */
internal fun nectoRecord(
    id: String,
    request: NectoRequestFields,
    response: NectoResponseFields?,
    outcome: NectoOutcomeFields,
): NectoNetworkRecord =
    NectoNetworkRecord(
        id = id,
        method = request.method,
        url = request.url,
        startedAtMilliseconds = request.startedAtMilliseconds.toDouble(),
        state =
            when (outcome.state) {
                InterceptedCall.State.STARTED -> NectoNetworkRecord.State.PENDING
                InterceptedCall.State.COMPLETED -> NectoNetworkRecord.State.COMPLETED
                InterceptedCall.State.FAILED -> NectoNetworkRecord.State.FAILED
            },
        statusCode = response?.status,
        durationMilliseconds = outcome.durationMilliseconds?.toDouble(),
        responseByteCount = response?.body?.byteCount,
        errorSummary = outcome.errorSummary,
        requestHeaders = request.headers.toHeaderMap(),
        responseHeaders = response?.headers.orEmpty().toHeaderMap(),
        requestBody = request.body?.toNectoBody(request.headers.contentType()),
        responseBody = response?.body?.toNectoBody(response.headers.contentType()),
    )

/**
 * Necto's record keeps one value per header name. Repeated names (compared ignoring case) are joined with `, `
 * under the first spelling seen, in order.
 */
internal fun List<Header>.toHeaderMap(): Map<String, String> {
    val merged = LinkedHashMap<String, String>()
    val spelling = HashMap<String, String>()
    for (header in this) {
        val key = spelling.getOrPut(header.name.lowercase()) { header.name }
        merged[key] = merged[key]?.let { "$it, ${header.value}" } ?: header.value
    }
    return merged
}

private fun List<Header>.contentType(): String? = firstOrNull { it.name.equals("Content-Type", ignoreCase = true) }?.value

/** Necto decodes the text; the size and truncation are the core's (both cap at 524288 bytes). */
private fun CapturedBody.toNectoBody(contentType: String?): NectoNetworkRecord.Body =
    NectoNetworkRecord.Body.of(bytes, contentType, byteCount).copy(isTruncated = isTruncated)
