package io.github.citytexi.necto.networkinterceptor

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
