package io.github.citytexi.necto.networkinterceptor.ktor

import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorInnerAdapter
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttpConfig
import io.ktor.client.engine.okhttp.OkHttpEngine
import okhttp3.OkHttpClient

/**
 * Spec "한 호출 한 번 표식": an OkHttp engine has an inner adapter when an interceptor of `preconfigured` or of the
 * engine's `config { }` block implements [NetworkInterceptorInnerAdapter]. Other engines: `false`.
 *
 * The OkHttp engine is `compileOnly`: an app on another engine does not have its classes, so every OkHttp type is
 * touched inside [OkHttpInspection] and a missing class ends as `false`. The engine is recognized by type, not by
 * class name, so R8 renaming the class in a minified app does not change the answer. The one thing read by name,
 * Ktor's internal `OkHttpConfig.config`, is kept by the library's consumer R8 rules (`consumer-rules.pro`).
 */
internal actual fun engineHasInnerAdapter(engine: HttpClientEngine): Boolean =
    // A LinkageError is an Error, so this is runCatching, not runCatchingNonFatal; anything else is thrown again.
    runCatching { OkHttpInspection.hasInnerAdapter(engine) }
        // No OkHttp engine in the app, or a Ktor or OkHttp version whose classes differ from the ones compiled against.
        .getOrElse { e -> if (e is LinkageError) false else throw e }

/** Kept in its own object so the OkHttp types it names are resolved only when it is used. */
private object OkHttpInspection {
    fun hasInnerAdapter(engine: HttpClientEngine): Boolean {
        if (engine !is OkHttpEngine) return false
        val config = engine.config
        return preconfiguredHasInnerAdapter(config) || configBlockHasInnerAdapter(config)
    }

    private fun preconfiguredHasInnerAdapter(config: OkHttpConfig): Boolean =
        config.preconfigured?.interceptors?.any { it is NetworkInterceptorInnerAdapter } == true

    private fun configBlockHasInnerAdapter(config: OkHttpConfig): Boolean {
        val block = configBlock(config) ?: return false
        val builder = OkHttpClient.Builder()
        return runCatchingNonFatal {
            block(builder)
            builder.interceptors().any { it is NetworkInterceptorInnerAdapter }
        }
            // The app's own builder block failed on a bare builder; the engine applies it on top of other settings.
            .getOrDefault(false)
    }

    /**
     * `OkHttpConfig.config`, the block that `config { }`, `addInterceptor` and `addNetworkInterceptor` build up.
     * The property is `internal` to Ktor, so it is read by reflection: its public JVM getter (`getConfig$<module>`),
     * else its backing field. `null` if neither is found.
     */
    @Suppress("UNCHECKED_CAST")
    private fun configBlock(config: OkHttpConfig): ((OkHttpClient.Builder) -> Unit)? =
        runCatchingNonFatal {
            val type = OkHttpConfig::class.java
            val getter =
                type.methods.firstOrNull {
                    it.name.startsWith("getConfig$") && it.parameterCount == 0 && Function1::class.java.isAssignableFrom(it.returnType)
                }
            val value =
                if (getter != null) {
                    getter.invoke(config)
                } else {
                    type.getDeclaredField("config").apply { isAccessible = true }.get(config)
                }
            value as? (OkHttpClient.Builder) -> Unit
        }.getOrElse { e -> if (e is ReflectiveOperationException || e is SecurityException) null else throw e }
}
