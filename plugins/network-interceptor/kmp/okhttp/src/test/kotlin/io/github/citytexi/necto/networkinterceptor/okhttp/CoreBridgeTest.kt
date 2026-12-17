package io.github.citytexi.necto.networkinterceptor.okhttp

import kotlinx.coroutines.awaitCancellation
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private const val RELEASE_LIMIT_MILLISECONDS = 1_000L

class CoreBridgeTest {
    private val call = OkHttpClient().newCall(Request.Builder().url("http://localhost/").build())

    /** Runs [block] on a new thread; returns its result or what it threw, and how long it took. */
    private fun <T> onThread(
        afterStart: (Thread) -> Unit,
        block: () -> T,
    ): Pair<Result<T>, Long> {
        val result = CompletableFuture<Result<T>>()
        val start = System.nanoTime()
        val worker = thread { result.complete(runCatching(block)) }
        afterStart(worker)
        val outcome = result.get(5, TimeUnit.SECONDS)
        return outcome to TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
    }

    @Test fun returnsBlockResult() {
        assertEquals(42, CoreBridge.await(call) { 42 })
    }

    @Test fun blockRunsOffCallerThread() {
        val caller = Thread.currentThread()
        val blockThread = CoreBridge.await(call) { Thread.currentThread() }
        assertNotEquals(caller, blockThread)
    }

    @Test fun cancelReleasesWithin1s() {
        val (result, elapsed) =
            onThread({
                Thread.sleep(100)
                call.cancel()
            }) { CoreBridge.await(call) { awaitCancellation() } }
        val error = result.exceptionOrNull()
        assertIs<IOException>(error)
        assertEquals("Canceled", error.message)
        assertTrue(elapsed < RELEASE_LIMIT_MILLISECONDS + 100, "took $elapsed ms")
    }

    @Test fun interruptJoinsCleanupBeforeThrowing() {
        val cleaned = AtomicBoolean(false)
        val flagAfter = AtomicBoolean(false)
        val (result, elapsed) =
            onThread({
                Thread.sleep(100)
                it.interrupt()
            }) {
                try {
                    CoreBridge.await(call) {
                        try {
                            awaitCancellation()
                        } finally {
                            cleaned.set(true)
                        }
                    }
                } finally {
                    flagAfter.set(Thread.currentThread().isInterrupted)
                }
            }
        assertIs<WaitInterruptedException>(result.exceptionOrNull())
        assertTrue(cleaned.get(), "the block's cleanup ran before the exception")
        assertTrue(flagAfter.get(), "the interrupt flag is restored")
        assertTrue(elapsed < RELEASE_LIMIT_MILLISECONDS + 100, "took $elapsed ms")
    }
}
