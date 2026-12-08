package io.github.citytexi.necto.networkinterceptor

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.time.TimeSource

class NetworkInterceptorConfigTest {
    @Test
    fun timeSourceDefaultsToMonotonicAndIsCopied() {
        assertSame(TimeSource.Monotonic, NetworkInterceptorConfig.Default.timeSource)
        val custom =
            object : TimeSource {
                override fun markNow() = TimeSource.Monotonic.markNow()
            }
        val config = NetworkInterceptorConfig { timeSource = custom }
        assertSame(custom, config.timeSource)
        assertSame(custom, config.toBuilder().build().timeSource)
    }

    @Test
    fun breakpointTimeoutMustBePositive() {
        assertFailsWith<IllegalArgumentException> { NetworkInterceptorConfig { breakpointTimeoutMilliseconds = 0 } }
        assertFailsWith<IllegalArgumentException> { NetworkInterceptorConfig { breakpointTimeoutMilliseconds = -1 } }
        assertEquals(1L, NetworkInterceptorConfig { breakpointTimeoutMilliseconds = 1 }.breakpointTimeoutMilliseconds)
        // A huge timeout is allowed: deadlines saturate instead of overflowing.
        assertEquals(
            Long.MAX_VALUE,
            NetworkInterceptorConfig { breakpointTimeoutMilliseconds = Long.MAX_VALUE }.breakpointTimeoutMilliseconds,
        )
    }

    @Test
    fun startupWaitMustNotBeNegative() {
        assertFailsWith<IllegalArgumentException> { NetworkInterceptorConfig { startupWaitMilliseconds = -1 } }
        assertEquals(0L, NetworkInterceptorConfig { startupWaitMilliseconds = 0 }.startupWaitMilliseconds)
    }
}
