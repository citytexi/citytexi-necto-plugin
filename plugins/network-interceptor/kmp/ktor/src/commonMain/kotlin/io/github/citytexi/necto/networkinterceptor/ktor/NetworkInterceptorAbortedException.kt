package io.github.citytexi.necto.networkinterceptor.ktor

import kotlinx.io.IOException

/**
 * Thrown to the app when network-interceptor ends a call: by `abort` (contract section 7), or because the HTTP
 * client refused a request that a rule or a breakpoint edit changed. [cause] is the client's own exception then.
 */
public class NetworkInterceptorAbortedException(
    message: String,
    cause: Throwable?,
) : IOException(message, cause) {
    public constructor(message: String) : this(message, null)
}
