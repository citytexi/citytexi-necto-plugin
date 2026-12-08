package io.github.citytexi.necto.networkinterceptor.necto

import im.toss.necto.plugins.NectoNetworkRecord
import im.toss.necto.plugins.NectoNetworkReporting
import io.github.citytexi.necto.networkinterceptor.CallReporter
import io.github.citytexi.necto.networkinterceptor.CapturedBody
import io.github.citytexi.necto.networkinterceptor.Header
import io.github.citytexi.necto.networkinterceptor.InterceptedCall

/**
 * Sends the core's reports of rule-hit calls to Necto's Network panel. The core reports a call twice, when it
 * starts and when it ends, with the same id; each becomes one [NectoNetworkRecord].
 */
internal class NectoCallReporter(
    private val reporting: NectoNetworkReporting,
) : CallReporter {
    override fun report(call: InterceptedCall) {
        reporting.report(call.toNectoRecord())
    }
}

/** Reports to both when both are given. */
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
                    first.report(call)
                    second.report(call)
                }
            }
    }

internal fun InterceptedCall.toNectoRecord(): NectoNetworkRecord =
    nectoRecord(
        id = id,
        state = state,
        method = method,
        url = url,
        startedAtMilliseconds = startedAtMilliseconds,
        requestHeaders = requestHeaders,
        requestBody = requestBody,
        status = status,
        responseHeaders = responseHeaders,
        responseBody = responseBody,
        durationMilliseconds = durationMilliseconds,
        errorSummary = errorSummary,
    )

/** The mapping behind [toNectoRecord], field by field ([InterceptedCall] is created only by the core). */
internal fun nectoRecord(
    id: String,
    state: InterceptedCall.State,
    method: String,
    url: String,
    startedAtMilliseconds: Long,
    requestHeaders: List<Header>,
    requestBody: CapturedBody?,
    status: Int?,
    responseHeaders: List<Header>,
    responseBody: CapturedBody?,
    durationMilliseconds: Long?,
    errorSummary: String?,
): NectoNetworkRecord =
    NectoNetworkRecord(
        id = id,
        method = method,
        url = url,
        startedAtMilliseconds = startedAtMilliseconds.toDouble(),
        state =
            when (state) {
                InterceptedCall.State.STARTED -> NectoNetworkRecord.State.PENDING
                InterceptedCall.State.COMPLETED -> NectoNetworkRecord.State.COMPLETED
                InterceptedCall.State.FAILED -> NectoNetworkRecord.State.FAILED
            },
        statusCode = status,
        durationMilliseconds = durationMilliseconds?.toDouble(),
        responseByteCount = responseBody?.byteCount,
        errorSummary = errorSummary,
        requestHeaders = requestHeaders.toHeaderMap(),
        responseHeaders = responseHeaders.toHeaderMap(),
        requestBody = requestBody?.toNectoBody(requestHeaders.contentType()),
        responseBody = responseBody?.toNectoBody(responseHeaders.contentType()),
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
