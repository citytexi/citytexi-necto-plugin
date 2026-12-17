package io.github.citytexi.necto.networkinterceptor.okhttp

import java.io.InterruptedIOException

/**
 * The calling thread was interrupted while it waited for the core (a startup wait or a breakpoint). A type of its own
 * so the call ends as cancelled; a socket timeout is an [InterruptedIOException] too and is not a cancellation.
 */
internal class WaitInterruptedException(
    cause: InterruptedException,
) : InterruptedIOException("network-interceptor: interrupted while waiting") {
    init {
        initCause(cause)
    }
}
