package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.AbortReason

/** The [NetworkInterceptorAbortedException]s a call fails with. */
internal object Aborts {
    /** The core ended the call with [reason] (contract section 7 `abort`). */
    fun of(reason: AbortReason): NetworkInterceptorAbortedException {
        val message = reason.message
        return NetworkInterceptorAbortedException(if (message.contains("network-interceptor")) message else "network-interceptor: $message")
    }

    /**
     * OkHttp refused a request a rule or an edit changed. The core checks what it can (contract section 9) but not
     * every rule of OkHttp, such as its full IDNA host check; the call then fails like a network failure.
     */
    fun refused(cause: IllegalArgumentException): NetworkInterceptorAbortedException =
        NetworkInterceptorAbortedException("network-interceptor: OkHttp refused the edited request: ${cause.message}", cause)

    /** OkHttp refused a response a rule or an edit changed, such as a header name it does not allow. */
    fun refusedResponse(cause: IllegalArgumentException): NetworkInterceptorAbortedException =
        NetworkInterceptorAbortedException("network-interceptor: OkHttp refused the edited response: ${cause.message}", cause)

    fun unusableUrl(url: String): NetworkInterceptorAbortedException =
        NetworkInterceptorAbortedException("network-interceptor: the request URL $url cannot be used")
}
