package io.github.citytexi.necto.networkinterceptor.okhttp

import java.io.IOException

/**
 * Thrown to the app when network-interceptor ends a call: by `abort` (contract section 7), or because OkHttp refused a
 * request that a rule or a breakpoint edit changed. [cause] is OkHttp's own exception then.
 *
 * An [IOException], like every other network failure: OkHttp passes it to `Callback.onFailure` for `enqueue` calls
 * instead of crashing the dispatcher thread.
 */
public class NetworkInterceptorAbortedException(
    message: String,
    cause: Throwable?,
) : IOException(message, cause) {
    public constructor(message: String) : this(message, null)
}
