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
internal class NectoCallReporter(private val reporting: NectoNetworkReporting) : CallReporter {
    override fun report(call: InterceptedCall) {
        reporting.report(call.toNectoRecord())
    }
}

internal fun InterceptedCall.toNectoRecord(): NectoNetworkRecord = NectoNetworkRecord(
    id = id,
    method = method,
    url = url,
    startedAtMilliseconds = startedAtMilliseconds.toDouble(),
    state = when (state) {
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
