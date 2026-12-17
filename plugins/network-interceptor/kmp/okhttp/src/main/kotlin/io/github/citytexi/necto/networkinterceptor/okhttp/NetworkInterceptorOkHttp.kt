package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorCore
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorInnerAdapter
import io.github.citytexi.necto.networkinterceptor.PASS_THROUGH_HEADER
import okhttp3.Interceptor
import okhttp3.Response
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

private const val CALL_ID_BYTES = 16
private const val BYTE_MASK = 0xff
private const val HEX_RADIX = 16
private const val HEX_DIGITS_PER_BYTE = 2

/**
 * Applies network-interceptor rules to the calls of an `OkHttpClient` (contract sections 6-8): mock responses, request
 * and response changes, and breakpoints, as the Necto panel sets them.
 *
 * Add it as an application interceptor, after the app's own interceptors so it sees the request as the app sends it:
 *
 * ```
 * // core: NetworkInterceptorPlugin(context).core in the debug source set, null in release.
 * OkHttpClient.Builder().addInterceptor(NetworkInterceptorOkHttp(core)).build()
 * ```
 *
 * - [core] `null` (a release build) only removes the marker header (below) and changes nothing else.
 * - As a network interceptor (`addNetworkInterceptor`) it applies no rules and logs a warning once: there it would
 *   match every redirect hop again (contract section 6 "호출 단위").
 * - A call the outer Ktor adapter already handles carries the `X-Necto-Interceptor-Pass` header with a token the core
 *   issued; such a call passes through without the core (contract section 6 "한 호출에 한 번"). The header is always
 *   removed, so it never reaches the server.
 * - The interceptor blocks OkHttp's thread while the core waits (startup wait, breakpoint). A call cancelled with
 *   `Call.cancel()` or `callTimeout` stops waiting within 50 milliseconds and fails with `IOException("Canceled")`.
 * - `abort` and a request OkHttp refuses after an edit fail the call with [NetworkInterceptorAbortedException].
 *
 * Needs OkHttp 4.12.0 or newer.
 */
public class NetworkInterceptorOkHttp internal constructor(
    private val calls: CoreCalls?,
) : Interceptor,
    NetworkInterceptorInnerAdapter {
    public constructor(core: NetworkInterceptorCore?) : this(core?.let(::RealCoreCalls))

    private val warnedNetworkInterceptor = AtomicBoolean(false)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val tokens = request.headers(PASS_THROUGH_HEADER)
        val stripped = if (tokens.isEmpty()) request else request.newBuilder().removeHeader(PASS_THROUGH_HEADER).build()
        val calls = calls
        return if (calls == null || tokens.any(calls::isPassThrough) || isNetworkInterceptor(chain, calls)) {
            chain.proceed(stripped)
        } else {
            OkHttpCall(calls, chain, newCallId()).run(stripped)
        }
    }

    /** A network interceptor has a connection; it applies no rules there and warns once (see the class comment). */
    private fun isNetworkInterceptor(
        chain: Interceptor.Chain,
        calls: CoreCalls,
    ): Boolean {
        if (chain.connection() == null) return false
        if (warnedNetworkInterceptor.compareAndSet(false, true)) {
            calls.logger.log(
                InterceptorLogger.Level.WARN,
                "network-interceptor: NetworkInterceptorOkHttp is a network interceptor here and applies no rules; " +
                    "add it with addInterceptor",
            )
        }
        return true
    }

    private fun newCallId(): String {
        val bytes = Random.nextBytes(CALL_ID_BYTES)
        return "okhttp-" +
            bytes.joinToString("") { (it.toInt() and BYTE_MASK).toString(HEX_RADIX).padStart(HEX_DIGITS_PER_BYTE, '0') }
    }
}
