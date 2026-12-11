package io.github.citytexi.necto.networkinterceptor.necto

import im.toss.necto.plugins.NectoNetworkRecord
import im.toss.necto.plugins.NectoNetworkReporting
import io.github.citytexi.necto.networkinterceptor.BodyPresence
import io.github.citytexi.necto.networkinterceptor.CallOutcome
import io.github.citytexi.necto.networkinterceptor.CallReporter
import io.github.citytexi.necto.networkinterceptor.CapturedBody
import io.github.citytexi.necto.networkinterceptor.InterceptedCall
import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorConfig
import io.github.citytexi.necto.networkinterceptor.RequestDecision
import io.github.citytexi.necto.networkinterceptor.RequestHead
import io.github.citytexi.necto.networkinterceptor.ResponseDecision
import io.github.citytexi.necto.networkinterceptor.ResponseHead
import io.github.citytexi.necto.networkinterceptor.ResponseStep
import kotlinx.coroutines.CoroutineScope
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
        response: NectoResponseFields? = null,
        duration: Long? = null,
        error: String? = null,
    ) = nectoRecord(
        id = "call-1",
        request =
            NectoRequestFields(
                method = "POST",
                url = "https://api.example.com/orders",
                startedAtMilliseconds = BASE_TIME,
                headers = listOf(header("Content-Type", "application/json"), header("X-A", "1"), header("x-a", "2")),
                body = """{"n":1}""".encodeToByteArray().let { CapturedBody { bytes = it } },
            ),
        response = response,
        outcome = NectoOutcomeFields(state, duration, error),
    )

    @Test fun startAndEndReportsBecomeTwoRecordsWithTheSameId() {
        val reporting = RecordingReporting()
        reporting.report(call(InterceptedCall.State.STARTED))
        val bytes = "ok".encodeToByteArray()
        reporting.report(
            call(
                InterceptedCall.State.COMPLETED,
                response =
                    NectoResponseFields(
                        status = 201,
                        headers = listOf(header("content-type", "text/plain")),
                        body =
                            CapturedBody {
                                this.bytes = bytes
                                byteCount = 600_000
                                isTruncated = true
                            },
                    ),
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

    @Test fun nectoReportingStillGetsReportsWhenTheConfigReporterThrows() =
        runTest {
            val reporting = RecordingReporting()
            val logged = mutableListOf<String>()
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
                                    override fun report(call: InterceptedCall): Unit = error("app reporter broke")
                                }
                        },
                    reporting = reporting,
                    defaultLogger =
                        object : InterceptorLogger {
                            override fun log(
                                level: InterceptorLogger.Level,
                                message: String,
                            ) {
                                logged += message
                            }
                        },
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
            assertEquals(2, reporting.records.size)
            // One failure log per report: the start and the end report each hit the throwing reporter.
            val reporterFailures = logged.filter { it.startsWith("call reporter failed") }
            assertEquals(List(2) { "call reporter failed: app reporter broke" }, reporterFailures)
        }

    @Test fun sameFailureFromBothReportersIsLoggedAsItself() =
        runTest {
            // A cached exception object thrown by both reporters: attaching it to itself as suppressed would throw
            // IllegalArgumentException("Self-suppression not permitted") and hide the real failure.
            val shared = IllegalStateException("shared failure")
            val logged = mutableListOf<String>()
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
                                    override fun report(call: InterceptedCall): Unit = throw shared
                                }
                        },
                    reporting =
                        object : NectoNetworkReporting {
                            override fun report(record: NectoNetworkRecord): Unit = throw shared
                        },
                    defaultLogger =
                        object : InterceptorLogger {
                            override fun log(
                                level: InterceptorLogger.Level,
                                message: String,
                            ) {
                                logged += message
                            }
                        },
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
            val reporterFailures = logged.filter { it.startsWith("call reporter failed") }
            assertEquals(List(2) { "call reporter failed: shared failure" }, reporterFailures)
            assertEquals(emptyList(), shared.suppressed.toList())
        }

    @Test fun recordCarriesEveryFieldOfTheInterceptedCall() =
        runTest {
            val (call, record) = runFieldCall(backgroundScope)
            assertEquals(InterceptedCall.State.COMPLETED, call.state)
            assertEquals(call.id, record.id)
            assertEquals(call.method, record.method)
            assertEquals(call.url, record.url)
            assertEquals(call.startedAtMilliseconds.toDouble(), record.startedAtMilliseconds)
            assertEquals(NectoNetworkRecord.State.COMPLETED, record.state)
            assertEquals(call.status, record.statusCode)
            assertEquals(call.durationMilliseconds?.toDouble(), record.durationMilliseconds)
            assertEquals(call.responseBody?.byteCount, record.responseByteCount)
            assertEquals(call.errorSummary, record.errorSummary)
            assertEquals(call.requestHeaders.toHeaderMap(), record.requestHeaders)
            assertEquals(call.responseHeaders.toHeaderMap(), record.responseHeaders)
            assertEquals(call.requestBody?.bytes?.decodeToString(), record.requestBody?.text)
            assertEquals(call.responseBody?.bytes?.decodeToString(), record.responseBody?.text)
            // Inputs differ from each other, so a swapped field is caught.
            assertEquals(201, record.statusCode)
            assertEquals("a", record.requestHeaders["X-Req"])
            assertEquals("b", record.responseHeaders["X-Res"])
            assertEquals("""{"req":1}""", record.requestBody?.text)
            assertEquals("""{"a":2}""", record.responseBody?.text)
            assertEquals("application/json", record.requestBody?.contentType)
            assertEquals("text/plain", record.responseBody?.contentType)
        }

    private suspend fun runFieldCall(scope: CoroutineScope): Pair<InterceptedCall, NectoNetworkRecord> {
        val reporting = RecordingReporting()
        val own = mutableListOf<InterceptedCall>()
        val plugin =
            NetworkInterceptorPlugin(
                storage = MemoryRuleStorage(),
                connection = { FakeConnection(true) },
                config =
                    NetworkInterceptorConfig {
                        startupWaitMilliseconds = 0
                        this.scope = scope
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
        addFieldRules(plugin)
        driveFieldCall(plugin)
        return own.last() to reporting.records.last()
    }

    private suspend fun addFieldRules(plugin: NetworkInterceptorPlugin) {
        val replacement = """{"encoding":"utf8","data":"{\"req\":1}"}"""
        plugin.core.handlers.rulesSet(
            json(
                """{"rule":{"id":"m","enabled":true,"match":{"url":{"type":"glob","value":"*"}},
            "action":{"type":"modify","target":"request","operations":[
            {"op":"setHeader","name":"X-Req","value":"a"},
            {"op":"setHeader","name":"Content-Type","value":"application/json"},
            {"op":"replaceBody","body":$replacement}]}}}""",
            ),
        )
        plugin.core.handlers.rulesSet(
            json(
                """{"rule":{"id":"k","enabled":true,"match":{"url":{"type":"glob","value":"*"}},
            "action":{"type":"mock","response":{"status":201,
            "headers":[{"name":"Content-Type","value":"text/plain"},{"name":"X-Res","value":"b"}],
            "body":{"encoding":"utf8","data":"{\"a\":1}"}}}}}""",
            ),
        )
        // A response rule that reads the body makes the core ask for it, so the call reports a response body.
        plugin.core.handlers.rulesSet(
            json(
                """{"rule":{"id":"p","enabled":true,"match":{"url":{"type":"glob","value":"*"}},
            "action":{"type":"modify","target":"response","operations":[
            {"op":"patchJson","patch":[{"op":"replace","path":"/a","value":2}]}]}}}""",
            ),
        )
    }

    private suspend fun driveFieldCall(plugin: NetworkInterceptorPlugin) {
        val head =
            RequestHead {
                method = "POST"
                url = "https://api.example.com/orders"
                body = BodyPresence.NONE
            }
        val respond = assertIs<RequestDecision.Respond>(plugin.core.beginCall("c1", head))
        val responseHead =
            ResponseHead {
                status = respond.status
                headers = respond.headers
                body = BodyPresence.READABLE
            }
        assertIs<ResponseStep.NeedBody>(plugin.core.receiveResponse("c1", responseHead))
        val bytes = respond.bytes!!
        assertIs<ResponseDecision.Deliver>(
            plugin.core.provideResponseBody(
                "c1",
                CapturedBody {
                    this.bytes = bytes
                    byteCount = bytes.size.toLong()
                },
            ),
        )
        plugin.core.endCall("c1", CallOutcome.COMPLETED)
    }
}
