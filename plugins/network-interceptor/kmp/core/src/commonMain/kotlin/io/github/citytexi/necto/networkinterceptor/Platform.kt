package io.github.citytexi.necto.networkinterceptor

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.TimeSource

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

/** One report of a call a rule changed. Only the core creates these. */
public class InterceptedCall internal constructor(
    id: String,
    state: State,
    request: InterceptedRequest,
    response: InterceptedResponse?,
    durationMilliseconds: Long?,
    errorSummary: String?,
) {
    public val id: String = id
    public val state: State = state
    public val method: String = request.method
    public val url: String = request.url
    public val startedAtMilliseconds: Long = request.startedAtMilliseconds
    public val requestHeaders: List<Header> = request.headers
    public val requestBody: CapturedBody? = request.body
    public val status: Int? = response?.status
    public val responseHeaders: List<Header> = response?.headers ?: emptyList()
    public val responseBody: CapturedBody? = response?.body
    public val durationMilliseconds: Long? = durationMilliseconds
    public val errorSummary: String? = errorSummary

    public enum class State { STARTED, COMPLETED, FAILED }
}

public interface InterceptorLogger {
    public fun log(
        level: Level,
        message: String,
    )

    public enum class Level { DEBUG, INFO, WARN, ERROR }

    public companion object {
        public val None: InterceptorLogger =
            object : InterceptorLogger {
                override fun log(
                    level: Level,
                    message: String,
                ) {}
            }
    }
}

public interface Clock {
    public fun nowEpochMilliseconds(): Long

    public companion object {
        public val System: Clock =
            object : Clock {
                override fun nowEpochMilliseconds(): Long = currentEpochMilliseconds()
            }
    }
}

internal expect fun currentEpochMilliseconds(): Long

private const val DEFAULT_STARTUP_WAIT_MILLISECONDS = 3_000L
private const val DEFAULT_BREAKPOINT_TIMEOUT_MILLISECONDS = 30_000L

/**
 * Options of a [NetworkInterceptorCore]. Create one with the builder function:
 * ```
 * NetworkInterceptorConfig { startupWaitMilliseconds = 0; logger = myLogger }
 * ```
 * or with [Builder] from Java and Swift. Every option has a default, and a new option is added as a new builder
 * property, so adding options never changes an existing constructor or function signature.
 */
public class NetworkInterceptorConfig private constructor(
    builder: Builder,
) {
    /**
     * Contract section 2 startup wait: how long a matching call waits for Necto after the core is created. 0 or more;
     * [Builder.build] throws [IllegalArgumentException] for a negative value.
     */
    public val startupWaitMilliseconds: Long =
        builder.startupWaitMilliseconds.also {
            require(it >= 0) { "startupWaitMilliseconds must be 0 or more: $it" }
        }

    /**
     * Contract section 7: how long a breakpoint stays paused before it ends as `timeout`. 1 or more; [Builder.build]
     * throws [IllegalArgumentException] otherwise. A huge value (up to [Long.MAX_VALUE]) is allowed: the reported
     * `deadlineAtMilliseconds` then saturates at [Long.MAX_VALUE] instead of overflowing.
     */
    public val breakpointTimeoutMilliseconds: Long =
        builder.breakpointTimeoutMilliseconds.also {
            require(it > 0) { "breakpointTimeoutMilliseconds must be 1 or more: $it" }
        }

    /** Where calls that a rule changed are reported. Null reports nothing. */
    public val reporter: CallReporter? = builder.reporter

    /** Where the core logs. Null means the platform default: nothing for the core alone, Logcat in `:necto`. */
    public val logger: InterceptorLogger? = builder.logger

    /**
     * Wall clock, read only for the absolute times the contract defines as Unix epoch times: a call's start time,
     * a breakpoint's `pausedAtMilliseconds`, and `deadlineAtMilliseconds` (wall clock now plus the remaining time).
     * Changing the device clock moves these times only. Waiting uses coroutine time, and durations use [timeSource].
     */
    public val clock: Clock = builder.clock

    /**
     * Monotonic time for elapsed and remaining times: a reported call's `durationMilliseconds` and a breakpoint's
     * `remainingMilliseconds`, so a device clock change does not move them. Defaults to [TimeSource.Monotonic];
     * tests can pass the virtual time source of `kotlinx-coroutines-test` (`testScheduler.timeSource`).
     */
    public val timeSource: TimeSource = builder.timeSource

    /**
     * Runs rule loading, the startup wait timer, connection tracking and debounced saves. Null means the core
     * makes its own (`SupervisorJob` on `Dispatchers.Default`). Keep a given scope alive as long as the core is
     * used. If it is cancelled (even before the core is created), calls go on without waiting, and when the stored
     * rules were not loaded yet they stay on disk untouched: nothing is written for the rest of the session.
     */
    public val scope: CoroutineScope? = builder.scope

    /** A builder that starts from this config's values. */
    public fun toBuilder(): Builder = Builder(this)

    public class Builder() {
        /** Starts from the values of [config]. */
        public constructor(config: NetworkInterceptorConfig) : this() {
            startupWaitMilliseconds = config.startupWaitMilliseconds
            breakpointTimeoutMilliseconds = config.breakpointTimeoutMilliseconds
            reporter = config.reporter
            logger = config.logger
            clock = config.clock
            timeSource = config.timeSource
            scope = config.scope
        }

        /** See [NetworkInterceptorConfig.startupWaitMilliseconds]. */
        public var startupWaitMilliseconds: Long = DEFAULT_STARTUP_WAIT_MILLISECONDS

        /** See [NetworkInterceptorConfig.breakpointTimeoutMilliseconds]. */
        public var breakpointTimeoutMilliseconds: Long = DEFAULT_BREAKPOINT_TIMEOUT_MILLISECONDS

        /** See [NetworkInterceptorConfig.reporter]. */
        public var reporter: CallReporter? = null

        /** See [NetworkInterceptorConfig.logger]. */
        public var logger: InterceptorLogger? = null

        /** See [NetworkInterceptorConfig.clock]. */
        public var clock: Clock = Clock.System

        /** See [NetworkInterceptorConfig.timeSource]. */
        public var timeSource: TimeSource = TimeSource.Monotonic

        /** See [NetworkInterceptorConfig.scope]. */
        public var scope: CoroutineScope? = null

        public fun build(): NetworkInterceptorConfig = NetworkInterceptorConfig(this)
    }

    public companion object {
        /** Every option at its default. */
        public val Default: NetworkInterceptorConfig = Builder().build()
    }
}

/** Builds a [NetworkInterceptorConfig]: options not set in [block] keep their defaults. */
public fun NetworkInterceptorConfig(block: NetworkInterceptorConfig.Builder.() -> Unit): NetworkInterceptorConfig =
    NetworkInterceptorConfig.Builder().apply(block).build()
