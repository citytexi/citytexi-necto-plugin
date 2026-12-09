package io.github.citytexi.necto.networkinterceptor

import io.github.citytexi.necto.networkinterceptor.internal.Gate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class GateTest {
    private class FakeConnection(
        initial: Boolean = false,
    ) : ConnectionState {
        val state = MutableStateFlow(initial)
        override val isConnected: StateFlow<Boolean> get() = state
    }

    @Test
    fun callAt2900msWaits100msThenFalse() =
        runTest {
            val conn = FakeConnection()
            val gate = Gate(conn, 3000, backgroundScope)
            delay(2900)
            val result = async { gate.awaitConnectionForStartup() }
            runCurrent()
            assertFalse(result.isCompleted)
            delay(100)
            assertFalse(result.await())
            assertEquals(3000, currentTime)
        }

    @Test
    fun connectInsideWindowReturnsTrueAtThatTime() =
        runTest {
            val conn = FakeConnection()
            val gate = Gate(conn, 3000, backgroundScope)
            val result = async { gate.awaitConnectionForStartup() }
            delay(1000)
            conn.state.value = true
            assertTrue(result.await())
            assertEquals(1000, currentTime)
        }

    @Test
    fun afterWindowClosedReturnsImmediately() =
        runTest {
            val conn = FakeConnection()
            val gate = Gate(conn, 3000, backgroundScope)
            delay(3001)
            val before = currentTime
            assertFalse(gate.awaitConnectionForStartup())
            assertFalse(gate.awaitSubscriberForStartup())
            assertEquals(before, currentTime)
        }

    @Test
    fun connectedReturnsTrueImmediately() =
        runTest {
            val gate = Gate(FakeConnection(true), 3000, backgroundScope)
            assertTrue(gate.awaitConnectionForStartup())
            assertEquals(0, currentTime)
        }

    @Test
    fun subscriberWaitNeedsConnectionAndSubscriber() =
        runTest {
            val conn = FakeConnection()
            val gate = Gate(conn, 3000, backgroundScope)
            val result = async { gate.awaitSubscriberForStartup() }
            delay(500)
            conn.state.value = true
            runCurrent()
            assertFalse(result.isCompleted)
            delay(500)
            gate.addSubscriber()
            assertTrue(result.await())
            assertEquals(1000, currentTime)
        }

    @Test
    fun subscriberWaitFalseWhenWindowClosesWithoutSubscriber() =
        runTest {
            val gate = Gate(FakeConnection(true), 3000, backgroundScope)
            assertFalse(gate.awaitSubscriberForStartup())
            assertEquals(3000, currentTime)
        }

    @Test
    fun releaseIsIdempotentAndCountReturnsToZero() =
        runTest {
            val gate = Gate(FakeConnection(true), 3000, backgroundScope)
            val a = gate.addSubscriber()
            val b = gate.addSubscriber()
            assertEquals(2, gate.subscriberCount.value)
            a()
            a()
            assertEquals(1, gate.subscriberCount.value)
            b()
            assertEquals(0, gate.subscriberCount.value)
        }

    /** Breakpoints read [Gate.disconnectEpoch]; nothing can hold the connection collector back from counting drops. */
    @Test
    fun everyDropIsCountedInTheEpoch() =
        runTest {
            val conn = FakeConnection(true)
            val gate = Gate(conn, 3000, backgroundScope)
            repeat(100) {
                conn.state.value = false
                runCurrent()
                conn.state.value = true
                runCurrent()
            }
            assertEquals(100L, gate.disconnectEpoch.value)
        }

    @Test
    fun disconnectEpochGrowsOncePerDropWithoutSubscribing() =
        runTest {
            val conn = FakeConnection(true)
            val gate = Gate(conn, 3000, backgroundScope)
            assertEquals(0L, gate.disconnectEpoch.value)
            conn.state.value = false
            runCurrent()
            conn.state.value = true
            runCurrent()
            assertEquals(1L, gate.disconnectEpoch.value)
            conn.state.value = false
            runCurrent()
            assertEquals(2L, gate.disconnectEpoch.value)
        }
}
