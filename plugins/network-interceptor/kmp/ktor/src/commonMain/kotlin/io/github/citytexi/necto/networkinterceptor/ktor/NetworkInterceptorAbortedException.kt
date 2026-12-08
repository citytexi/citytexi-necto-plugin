package io.github.citytexi.necto.networkinterceptor.ktor

import kotlinx.io.IOException

/** Thrown to the app when network-interceptor ends a call with `abort` (contract section 7). */
public class NetworkInterceptorAbortedException(message: String) : IOException(message)
