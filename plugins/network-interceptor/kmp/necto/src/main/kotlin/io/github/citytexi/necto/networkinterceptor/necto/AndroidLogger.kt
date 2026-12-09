package io.github.citytexi.necto.networkinterceptor.necto

import android.util.Log
import io.github.citytexi.necto.networkinterceptor.InterceptorLogger

internal object AndroidLogger : InterceptorLogger {
    private const val TAG = "NetworkInterceptor"

    override fun log(
        level: InterceptorLogger.Level,
        message: String,
    ) {
        val priority =
            when (level) {
                InterceptorLogger.Level.DEBUG -> Log.DEBUG
                InterceptorLogger.Level.INFO -> Log.INFO
                InterceptorLogger.Level.WARN -> Log.WARN
                InterceptorLogger.Level.ERROR -> Log.ERROR
            }
        Log.println(priority, TAG, message)
    }
}
