package io.github.citytexi.necto.networkinterceptor

import kotlinx.coroutines.flow.StateFlow

public interface ConnectionState {
    public val isConnected: StateFlow<Boolean>
}

public interface RuleStorage {
    public suspend fun read(): ByteArray?
    public suspend fun write(bytes: ByteArray)

    /** Called with the bytes of a stored file that could not be parsed, so the original is not lost. */
    public suspend fun preserveCorrupt(bytes: ByteArray) {}
}

public interface CallReporter {
    public fun report(call: InterceptedCall)
}

public class InterceptedCall(
    public val id: String,
    public val state: State,
    public val method: String,
    public val url: String,
    public val startedAtMilliseconds: Long,
    public val requestHeaders: List<Header>,
    public val requestBody: CapturedBody?,
    public val status: Int?,
    public val responseHeaders: List<Header>,
    public val responseBody: CapturedBody?,
    public val durationMilliseconds: Long?,
    public val errorSummary: String?,
) {
    public enum class State { STARTED, COMPLETED, FAILED }
}

public interface InterceptorLogger {
    public fun log(level: Level, message: String)

    public enum class Level { DEBUG, INFO, WARN, ERROR }

    public companion object {
        public val None: InterceptorLogger = object : InterceptorLogger {
            override fun log(level: Level, message: String) {}
        }
    }
}

public interface Clock {
    public fun nowEpochMilliseconds(): Long

    public companion object {
        public val System: Clock = object : Clock {
            override fun nowEpochMilliseconds(): Long = currentEpochMilliseconds()
        }
    }
}

internal expect fun currentEpochMilliseconds(): Long

public class NetworkInterceptorConfig(
    public val startupWaitMilliseconds: Long = 3_000,
    public val breakpointTimeoutMilliseconds: Long = 30_000,
)
