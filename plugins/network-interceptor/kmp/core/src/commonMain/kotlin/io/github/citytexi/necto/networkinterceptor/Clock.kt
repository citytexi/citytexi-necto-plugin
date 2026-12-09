package io.github.citytexi.necto.networkinterceptor

public interface Clock {
    public fun nowEpochMilliseconds(): Long

    public companion object {
        public val System: Clock =
            object : Clock {
                override fun nowEpochMilliseconds(): Long = currentEpochMilliseconds()
            }
    }
}
