package io.github.citytexi.necto.networkinterceptor

import io.github.citytexi.necto.networkinterceptor.internal.runCatchingNonFatal
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

/** [runCatchingNonFatal] catches what `catch (e: Exception)` caught, except cancellation. */
class NonFatalTest {
    @Test fun valueIsReturned() = assertEquals(Result.success(1), runCatchingNonFatal { 1 })

    @Test fun runtimeExceptionIsFailure() {
        val e = RuntimeException("boom")
        assertSame(e, runCatchingNonFatal<Int> { throw e }.exceptionOrNull())
    }

    @Test fun checkedExceptionIsFailure() {
        val e = Exception("checked")
        assertSame(e, runCatchingNonFatal<Int> { throw e }.exceptionOrNull())
    }

    @Test fun errorPropagates() {
        val e = AssertionError("fatal")
        assertSame(e, assertFailsWith<AssertionError> { runCatchingNonFatal<Int> { throw e } })
    }

    @Test fun cancellationPropagates() {
        val e = CancellationException("stop")
        assertSame(e, assertFailsWith<CancellationException> { runCatchingNonFatal<Int> { throw e } })
    }
}
