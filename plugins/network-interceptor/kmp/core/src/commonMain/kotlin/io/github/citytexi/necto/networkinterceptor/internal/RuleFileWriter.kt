package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import io.github.citytexi.necto.networkinterceptor.RuleStorage
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Writes the rule file: right away for rule changes, debounced for hit counts.
 * [encode] is called inside the write mutex so a slower, older write never lands last.
 */
internal class RuleFileWriter(
    private val storage: RuleStorage,
    private val logger: InterceptorLogger,
    private val scope: CoroutineScope,
    private val isReadOnly: () -> Boolean,
    private val encode: () -> ByteArray,
) {
    private val lock = SynchronizedObject()
    private var savePending = false
    private val writeMutex = Mutex()

    /** Saves once after [SAVE_DEBOUNCE_MILLISECONDS]; calls before that save join it. */
    fun scheduleSave() {
        val start =
            synchronized(lock) {
                if (savePending) {
                    false
                } else {
                    savePending = true
                    true
                }
            }
        if (!start) return
        scope.launch {
            delay(SAVE_DEBOUNCE_MILLISECONDS)
            synchronized(lock) { savePending = false }
            persistNow()
        }
    }

    /** Saves now and finishes the write even if the caller is cancelled. */
    suspend fun saveNow() = withContext(NonCancellable) { persistNow() }

    private suspend fun persistNow() {
        if (isReadOnly()) {
            logger.log(InterceptorLogger.Level.WARN, "rule storage is read-only this session, skipping write")
            return
        }
        runCatchingNonFatal {
            writeMutex.withLock { storage.write(encode()) }
        }.onFailure { e ->
            logger.log(InterceptorLogger.Level.ERROR, "rule storage write failed: ${e.message}")
        }
    }

    companion object {
        const val SAVE_DEBOUNCE_MILLISECONDS = 500L
    }
}
