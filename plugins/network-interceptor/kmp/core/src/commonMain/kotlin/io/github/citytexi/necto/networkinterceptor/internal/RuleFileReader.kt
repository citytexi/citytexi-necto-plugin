package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import io.github.citytexi.necto.networkinterceptor.RuleStorage

/** Reads and decodes the stored rule file once at load, deciding whether it may be overwritten this session. */
internal object RuleFileReader {
    suspend fun read(
        storage: RuleStorage,
        logger: InterceptorLogger,
    ): RuleFileRead {
        val bytes =
            runCatchingNonFatal { storage.read() }.getOrElse { e ->
                logger.log(
                    InterceptorLogger.Level.ERROR,
                    "rule storage read failed, rules stay on disk untouched this session: ${e.message}",
                )
                return RuleFileRead(decoded = null, readOnly = true)
            }
        return if (bytes == null) RuleFileRead(decoded = null, readOnly = false) else interpret(bytes, storage, logger)
    }

    private suspend fun interpret(
        bytes: ByteArray,
        storage: RuleStorage,
        logger: InterceptorLogger,
    ): RuleFileRead {
        val version = StorageFormat.peekVersion(bytes)
        // A newer app version wrote this file: use what this version can read, but never rewrite it in a format
        // this version does not know (an older app installed over a newer one must not lose the newer data).
        val newerVersion = version?.takeIf { it > StorageFormat.CURRENT_VERSION }
        if (newerVersion != null) {
            logger.log(
                InterceptorLogger.Level.WARN,
                "rule storage formatVersion $newerVersion is newer than ${StorageFormat.CURRENT_VERSION}: " +
                    "reading it, never writing it this session",
            )
        }
        return runCatchingNonFatal { StorageFormat.decode(bytes) }.fold(
            onSuccess = { RuleFileRead(decoded = it, readOnly = newerVersion != null) },
            onFailure = { e -> RuleFileRead(decoded = null, readOnly = keepUnreadable(bytes, newerVersion, e, storage, logger)) },
        )
    }

    /** Logs why the file is not used and moves a corrupt one aside; returns whether it must not be overwritten. */
    private suspend fun keepUnreadable(
        bytes: ByteArray,
        newerVersion: Long?,
        cause: Throwable,
        storage: RuleStorage,
        logger: InterceptorLogger,
    ): Boolean {
        if (newerVersion != null) {
            logger.log(
                InterceptorLogger.Level.WARN,
                "rule storage in newer formatVersion $newerVersion cannot be read, starting empty: ${cause.message}",
            )
            return true
        }
        logger.log(InterceptorLogger.Level.ERROR, "rule storage is unreadable, starting empty: ${cause.message}")
        return runCatchingNonFatal { storage.preserveCorrupt(bytes) }.fold(
            onSuccess = { false },
            onFailure = { p ->
                logger.log(
                    InterceptorLogger.Level.ERROR,
                    "could not preserve corrupt rule storage, not overwriting it this session: ${p.message}",
                )
                true
            },
        )
    }
}
