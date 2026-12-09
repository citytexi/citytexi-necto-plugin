package io.github.citytexi.necto.networkinterceptor.necto

import im.toss.necto.plugins.NectoNetworkRecord
import im.toss.necto.plugins.NectoNetworkReporting
import io.github.citytexi.necto.networkinterceptor.BodyPresence
import io.github.citytexi.necto.networkinterceptor.CallOutcome
import io.github.citytexi.necto.networkinterceptor.CallReporter
import io.github.citytexi.necto.networkinterceptor.CapturedBody
import io.github.citytexi.necto.networkinterceptor.Header
import io.github.citytexi.necto.networkinterceptor.InterceptedCall
import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorConfig
import io.github.citytexi.necto.networkinterceptor.RequestDecision
import io.github.citytexi.necto.networkinterceptor.RequestHead
import io.github.citytexi.necto.networkinterceptor.ResponseDecision
import io.github.citytexi.necto.networkinterceptor.ResponseHead
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class NectoReportingTest {
    private class RecordingReporting : NectoNetworkReporting {
        val records = mutableListOf<NectoNetworkRecord>()

        override fun report(record: NectoNetworkRecord) {
            records += record
        }
    }

    private fun call(
        state: InterceptedCall.State,
        status: Int? = null,
        responseHeaders: List<Header> = emptyList(),
        responseBody: CapturedBody? = null,
        duration: Long? = null,
        error: String? = null,
    ) = nectoRecord(
        id = "call-1",
        state = state,
        method = "POST",
        url = "https://api.example.com/orders",
        startedAtMilliseconds = BASE_TIME,
        requestHeaders = listOf(header("Content-Type", "application/json"), header("X-A", "1"), header("x-a", "2")),
        requestBody = """{"n":1}""".encodeToByteArray().let { CapturedBody { bytes = it } },
        status = status,
        responseHeaders = responseHeaders,
        responseBody = responseBody,
        durationMilliseconds = duration,
        errorSummary = error,
    )

    @Test fun startAndEndReportsBecomeTwoRecordsWithTheSameId() {
        val reporting = RecordingReporting()
        reporting.report(call(InterceptedCall.State.STARTED))
        val bytes = "ok".encodeToByteArray()
        reporting.report(
            call(
                InterceptedCall.State.COMPLETED,
                status = 201,
                responseHeaders = listOf(header("content-type", "text/plain")),
                responseBody =
                    CapturedBody {
                        this.bytes = bytes
                        byteCount = 600_000
                        isTruncated = true
                    },
                duration = 42,
            ),
        )

        assertEquals(2, reporting.records.size)
        val (start, end) = reporting.records
        assertEquals("call-1", start.id)
        assertEquals(start.id, end.id)
        assertEquals(NectoNetworkRecord.State.PENDING, start.state)
        assertEquals(NectoNetworkRecord.State.COMPLETED, end.state)

        assertEquals("POST", start.method)
        assertEquals("https://api.example.com/orders", start.url)
        assertEquals(BASE_TIME.toDouble(), start.startedAtMilliseconds)
        assertNull(start.statusCode)
        assertNull(start.durationMilliseconds)
        assertEquals(mapOf("Content-Type" to "application/json", "X-A" to "1, 2"), start.requestHeaders)
        assertEquals("""{"n":1}""", start.requestBody?.text)
        assertEquals("application/json", start.requestBody?.contentType)

        assertEquals(201, end.statusCode)
        assertEquals(42.0, end.durationMilliseconds)
        assertEquals(600_000L, end.responseByteCount)
        assertEquals(600_000L, end.responseBody?.byteCount)
        assertEquals(true, end.responseBody?.isTruncated)
        assertEquals("text/plain", end.responseBody?.contentType)
        assertEquals(mapOf("content-type" to "text/plain"), end.responseHeaders)
    }

    @Test fun failedCallKeepsItsSummary() {
        val reporting = RecordingReporting()
        reporting.report(call(InterceptedCall.State.FAILED, duration = 5, error = "aborted"))
        val record = reporting.records.single()
        assertEquals(NectoNetworkRecord.State.FAILED, record.state)
        assertEquals("aborted", record.errorSummary)
        assertNull(record.responseBody)
        assertNull(record.responseByteCount)
    }

    @Test fun pluginReportsHitCallsToTheNetworkPanel() =
        runTest {
            val reporting = RecordingReporting()
            val plugin =
                NetworkInterceptorPlugin(
                    storage = MemoryRuleStorage(),
                    connection = { FakeConnection(true) },
                    config =
                        NetworkInterceptorConfig {
                            startupWaitMilliseconds = 0
                            scope = backgroundScope
                        },
                    reporting = reporting,
                    defaultLogger = InterceptorLogger.None,
                )
            plugin.core.handlers.rulesSet(
                json(
                    """{"rule":{"id":"m","enabled":true,"match":{"url":{"type":"glob","value":"*"}},
                "action":{"type":"modify","target":"request","operations":[{"op":"setHeader","name":"X-A","value":"1"}]}}}""",
                ),
            )
            val head =
                RequestHead {
                    method = "GET"
                    url = "https://api.example.com/users/1"
                    body = BodyPresence.NONE
                }
            assertIs<RequestDecision.Proceed>(plugin.core.beginCall("c1", head))
            assertIs<ResponseDecision.Deliver>(
                plugin.core.receiveResponse(
                    "c1",
                    ResponseHead {
                        status = 204
                        body = BodyPresence.NONE
                    },
                ),
            )
            plugin.core.endCall("c1", CallOutcome.COMPLETED)

            assertEquals(listOf("c1", "c1"), reporting.records.map { it.id })
            assertEquals(
                listOf(NectoNetworkRecord.State.PENDING, NectoNetworkRecord.State.COMPLETED),
                reporting.records.map { it.state },
            )
            assertEquals("1", reporting.records[0].requestHeaders["X-A"])
            assertEquals(204, reporting.records[1].statusCode)
        }

    @Test fun configReporterAndNectoReportingBothGetReports() =
        runTest {
            val reporting = RecordingReporting()
            val own = mutableListOf<InterceptedCall>()
            val plugin =
                NetworkInterceptorPlugin(
                    storage = MemoryRuleStorage(),
                    connection = { FakeConnection(true) },
                    config =
                        NetworkInterceptorConfig {
                            startupWaitMilliseconds = 0
                            scope = backgroundScope
                            reporter =
                                object : CallReporter {
                                    override fun report(call: InterceptedCall) {
                                        own += call
                                    }
                                }
                        },
                    reporting = reporting,
                    defaultLogger = InterceptorLogger.None,
                )
            plugin.core.handlers.rulesSet(
                json(
                    """{"rule":{"id":"m","enabled":true,"match":{"url":{"type":"glob","value":"*"}},
                "action":{"type":"modify","target":"request","operations":[{"op":"setHeader","name":"X-A","value":"1"}]}}}""",
                ),
            )
            val head =
                RequestHead {
                    method = "GET"
                    url = "https://api.example.com/users/1"
                    body = BodyPresence.NONE
                }
            assertIs<RequestDecision.Proceed>(plugin.core.beginCall("c1", head))
            plugin.core.endCall("c1", CallOutcome.COMPLETED)
            assertEquals(2, own.size)
            assertEquals(own.map { it.id }, reporting.records.map { it.id })
        }
}
