package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.ConnectionState
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Answers whether rules apply (connection) and whether a breakpoint may pause (connection + subscriber),
 * including the one-time startup wait window that opens when the Gate is created.
 */
internal class Gate(
    private val connection: ConnectionState,
    startupWaitMilliseconds: Long,
    scope: CoroutineScope,
) {
    private val windowOpen = MutableStateFlow(startupWaitMilliseconds > 0)
    private val subscribers = MutableStateFlow(0)
    private val disconnectEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 64)
    private val epoch = MutableStateFlow(0L)

    val isConnected: Boolean get() = connection.isConnected.value
    val subscriberCount: StateFlow<Int> get() = subscribers.asStateFlow()
    val disconnects: Flow<Unit> get() = disconnectEvents.asSharedFlow()

    /**
     * Grows by one on each connected-to-disconnected transition Gate observes. Unlike [disconnects], a reader
     * that records the value and compares it later cannot miss a transition that happened in between.
     */
    val disconnectEpoch: StateFlow<Long> get() = epoch.asStateFlow()

    /** Whether the one-time startup wait window (contract section 2) is still open. */
    val isStartupWindowOpen: Boolean get() = windowOpen.value

    init {
        if (startupWaitMilliseconds > 0) {
            scope.launch {
                delay(startupWaitMilliseconds)
                windowOpen.value = false
            }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var previous = connection.isConnected.value
            connection.isConnected.collect { now ->
                if (previous && !now) {
                    epoch.update { it + 1 }
                    disconnectEvents.emit(Unit)
                }
                previous = now
            }
        }
    }

    /** Ends the startup wait window early, for example when the scope that runs its timer is gone. */
    fun closeStartupWindow() {
        windowOpen.value = false
    }

    fun addSubscriber(): () -> Unit {
        subscribers.update { it + 1 }
        val released = atomic(false)
        return {
            if (released.compareAndSet(false, true)) subscribers.update { it - 1 }
        }
    }

    suspend fun awaitConnectionForStartup(): Boolean {
        if (!windowOpen.value) return isConnected
        combine(connection.isConnected, windowOpen) { connected, open -> connected || !open }.first { it }
        return isConnected
    }

    suspend fun awaitSubscriberForStartup(): Boolean {
        if (!windowOpen.value) return isConnected && subscribers.value > 0
        combine(connection.isConnected, subscribers, windowOpen) { connected, count, open ->
            (connected && count > 0) || !open
        }.first { it }
        return isConnected && subscribers.value > 0
    }
}
