package io.github.citytexi.necto.networkinterceptor.okhttp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import java.io.IOException

/**
 * The blocking boundary between OkHttp's interceptor thread and the suspending core.
 *
 * The core's work runs on [Dispatchers.Default], never on the calling thread or on `Dispatchers.Main`, so a call made
 * from a blocked main thread still resumes, and the core's cancellation cleanup (ending a paused breakpoint) runs even
 * when the calling thread is interrupted.
 *
 * Known limit: a call that blocks a `Dispatchers.Default` thread (for example `execute()` inside
 * `withContext(Dispatchers.Default)`) takes one of that pool's threads while it waits. If every Default thread waits on
 * a paused call, the core's resume and timeout work may have no thread to run on; `Call.cancel()` still works, because
 * the cancellation check runs on the waiting thread. Make blocking calls on an IO thread, as OkHttp expects.
 */
internal object CoreBridge {
    /**
     * How often a waiting call checks `Call.isCanceled()`, in milliseconds: the longest a call cancelled with
     * `Call.cancel()` (or by `callTimeout`) keeps its thread while it waits for the core. OkHttp has no cancellation
     * callback an interceptor can use, so the call is polled.
     */
    const val CANCEL_POLL_INTERVAL_MILLISECONDS: Long = 50L

    /**
     * Runs [block] on [dispatcher] and blocks the calling thread until it returns. Throws `IOException("Canceled")`, as OkHttp does,
     * when [call] is cancelled meanwhile, and [WaitInterruptedException] when the thread is interrupted; in both cases
     * [block] is cancelled first.
     */
    fun <T> await(
        call: Call,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        block: suspend () -> T,
    ): T {
        val work = CoroutineScope(dispatcher).async { block() }
        try {
            return runBlocking { awaitUnlessCancelled(call, work) }
        } catch (e: InterruptedException) {
            throw interrupted(work, e)
        } catch (e: CancellationException) {
            throw if (call.isCanceled()) IOException("Canceled", e) else e
        }
    }

    /** Cancels [work] and waits for its cleanup, then restores the interrupt flag. */
    private fun interrupted(
        work: Deferred<*>,
        cause: InterruptedException,
    ): WaitInterruptedException {
        work.cancel()
        // runBlocking cleared the interrupt flag when it threw, so this wait is not interrupted again.
        runBlocking { work.join() }
        Thread.currentThread().interrupt()
        return WaitInterruptedException(cause)
    }

    private suspend fun <T> CoroutineScope.awaitUnlessCancelled(
        call: Call,
        work: Deferred<T>,
    ): T {
        val watch =
            launch {
                while (!call.isCanceled()) delay(CANCEL_POLL_INTERVAL_MILLISECONDS)
                work.cancel()
            }
        try {
            return work.await()
        } finally {
            watch.cancel()
        }
    }
}
