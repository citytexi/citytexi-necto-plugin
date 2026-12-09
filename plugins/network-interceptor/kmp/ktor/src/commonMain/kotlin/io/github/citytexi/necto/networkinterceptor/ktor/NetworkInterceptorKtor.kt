@file:kotlin.jvm.JvmName("NetworkInterceptorKtorKt")

package io.github.citytexi.necto.networkinterceptor.ktor

import io.github.citytexi.necto.networkinterceptor.AbortReason
import io.ktor.client.HttpClient
import io.ktor.client.call.HttpClientCall
import io.ktor.client.call.save
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.RedirectResponseException
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.plugins.api.ClientPlugin
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.HttpRequestPipeline
import io.ktor.client.statement.bodyAsText
import io.ktor.http.content.OutgoingContent
import io.ktor.http.takeFrom
import io.ktor.util.pipeline.PipelinePhase
import io.ktor.utils.io.charsets.MalformedInputException
import kotlinx.coroutines.CancellationException
import kotlin.random.Random

private const val FIRST_REDIRECT = 300
private const val LAST_REDIRECT = 399
private const val FIRST_CLIENT_ERROR = 400
private const val LAST_CLIENT_ERROR = 499
private const val FIRST_SERVER_ERROR = 500
private const val LAST_SERVER_ERROR = 599

private const val CALL_ID_BYTES = 16
private const val BYTE_MASK = 0xff
private const val HEX_RADIX = 16
private const val HEX_DIGITS_PER_BYTE = 2

/**
 * Applies network-interceptor rules to the calls of an [HttpClient] (contract sections 6-8).
 *
 * ```
 * HttpClient(engine) { install(NetworkInterceptorKtor) { core = interceptorCore } }
 * ```
 *
 * The plugin works in its own request pipeline phase just before `HttpRequestPipeline.Send`, outside every
 * `HttpSend` interceptor (contract section 6 "호출 단위"). Redirects (`HttpRedirect`), retries
 * (`HttpRequestRetry`) and other re-sends happen inside one call whatever the install order: rules match the
 * request the app made once, and response rules apply to the final response the app gets.
 *
 * `expectSuccess`: the chain inside runs with `expectSuccess = false`, so an error response from the server
 * still goes through the response rules. If the app's request expects success and the response the app gets
 * (from the server, a rule or a mock) has a status of 300 or more, the plugin throws Ktor's own
 * `RedirectResponseException`, `ClientRequestException`, `ServerResponseException` or `ResponseException`, as
 * Ktor's default validation does. Limitation: custom `HttpResponseValidator { validateResponse { … } }` handlers
 * still run inside the chain, on the server's response before response rules apply; they do not see mocked or
 * modified responses.
 */
public val NetworkInterceptorKtor: ClientPlugin<NetworkInterceptorKtorConfig> =
    createClientPlugin("NetworkInterceptor", ::NetworkInterceptorKtorConfig) {
        val core = pluginConfig.core ?: return@createClientPlugin
        val marksCalls = engineHasInnerAdapter(client.engine)
        val client = client
        val phase = PipelinePhase("NetworkInterceptor")
        client.requestPipeline.insertPhaseBefore(HttpRequestPipeline.Send, phase)
        client.requestPipeline.intercept(phase) { subject ->
            // Not yet a body: HttpSend reports the missing transformation.
            val content = subject as? OutgoingContent ?: return@intercept
            val expectsSuccess = context.expectSuccess
            context.expectSuccess = false
            val call =
                try {
                    KtorCall(core, client, marksCalls, newCallId()) { body ->
                        proceedWith(body) as? HttpClientCall ?: error("network-interceptor: the send chain did not produce a call")
                    }.run(context, content)
                } finally {
                    context.expectSuccess = expectsSuccess
                }
            if (expectsSuccess) throwIfUnsuccessful(call)
            this.subject = call
            finish()
        }
    }

/**
 * Ktor's default response validation (`addDefaultResponseValidation`), applied to the response the app gets.
 * Uses the same exception types, so their messages have the same format.
 */
private suspend fun throwIfUnsuccessful(call: HttpClientCall) {
    val status = call.response.status.value
    if (status < FIRST_REDIRECT) return
    val saved = call.save()
    val response = saved.response
    val text =
        runCatchingNonFatal { response.bodyAsText() }
            .getOrElse { e -> if (e is MalformedInputException) "<body failed decoding>" else throw e }
    throw when (status) {
        in FIRST_REDIRECT..LAST_REDIRECT -> RedirectResponseException(response, text)
        in FIRST_CLIENT_ERROR..LAST_CLIENT_ERROR -> ClientRequestException(response, text)
        in FIRST_SERVER_ERROR..LAST_SERVER_ERROR -> ServerResponseException(response, text)
        else -> ResponseException(response, text)
    }
}

private fun newCallId(): String {
    val bytes = Random.nextBytes(CALL_ID_BYTES)
    return "ktor-" +
        bytes.joinToString("") { (it.toInt() and BYTE_MASK).toString(HEX_RADIX).padStart(HEX_DIGITS_PER_BYTE, '0') }
}

/** The exception a call the core ended with [reason] fails with. */
internal fun aborted(reason: AbortReason): NetworkInterceptorAbortedException {
    val message = reason.message
    return NetworkInterceptorAbortedException(if (message.contains("network-interceptor")) message else "network-interceptor: $message")
}

/**
 * Sets [url], a URL from a rule or a breakpoint edit, on [request].
 *
 * What is guaranteed: the core passes only absolute http or https URLs whose authority, port and host pass its
 * check (contract section 9; IPv6 literal syntax, percent-escapes, label and name lengths, RFC 3491 prohibited code
 * points). It does not apply every rule of every client: the full IDNA mapping, unassigned code points and the bidi
 * rule are not checked. So Ktor's parser can still refuse a URL here, and the engine can still refuse the request
 * later (handled where the request is sent). Either way the call fails with [NetworkInterceptorAbortedException], an
 * IOException like every other network failure, instead of letting the client's IllegalArgumentException reach the
 * app.
 */
internal fun applyUrl(
    request: HttpRequestBuilder,
    url: String,
) {
    try {
        request.url.takeFrom(url)
    } catch (e: IllegalArgumentException) {
        throw unusableUrl(url, e)
    } catch (e: IllegalStateException) {
        throw unusableUrlUnlessCancelled(url, e)
    }
}

/** A [CancellationException] (an [IllegalStateException]) is passed on as is, not turned into a URL failure. */
private fun unusableUrlUnlessCancelled(
    url: String,
    cause: IllegalStateException,
): Exception = if (cause is CancellationException) cause else unusableUrl(url, cause)

private fun unusableUrl(
    url: String,
    cause: Exception,
) = NetworkInterceptorAbortedException("network-interceptor: the request URL $url cannot be used: ${cause.message}", cause)
