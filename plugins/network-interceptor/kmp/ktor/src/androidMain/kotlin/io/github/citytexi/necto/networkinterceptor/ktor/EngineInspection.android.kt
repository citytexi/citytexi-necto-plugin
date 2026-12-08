package io.github.citytexi.necto.networkinterceptor.ktor

import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorInnerAdapter
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttpConfig
import okhttp3.OkHttpClient

/** Ktor's OkHttp engine. Compared by name, so the OkHttp classes load only when the app uses this engine. */
private const val OKHTTP_ENGINE = "io.ktor.client.engine.okhttp.OkHttpEngine"

/**
 * Spec "한 호출 한 번 표식": an OkHttp engine has an inner adapter when an interceptor of `preconfigured` or of the
 * engine's `config { }` block implements [NetworkInterceptorInnerAdapter]. Other engines: `false`.
 * The OkHttp engine is `compileOnly`: its types are touched only after the class name matched.
 */
internal actual fun engineHasInnerAdapter(engine: HttpClientEngine): Boolean {
    if (engine::class.java.name != OKHTTP_ENGINE) return false
    return try {
        OkHttpInspection.hasInnerAdapter(engine.config as OkHttpConfig)
    } catch (e: LinkageError) {
        // A Ktor or OkHttp version whose classes differ from the ones compiled against.
        false
    } catch (e: ClassCastException) {
        false
    }
}

/** Kept in its own object so the OkHttp types it names are resolved only when it is used. */
private object OkHttpInspection {
    fun hasInnerAdapter(config: OkHttpConfig): Boolean {
        if (config.preconfigured?.interceptors?.any { it is NetworkInterceptorInnerAdapter } == true) return true
        val block = configBlock(config) ?: return false
        val builder = OkHttpClient.Builder()
        return try {
            block(builder)
            builder.interceptors().any { it is NetworkInterceptorInnerAdapter }
        } catch (e: Exception) {
            // The app's own builder block failed on a bare builder; the engine applies it on top of other settings.
            false
        }
    }

    /**
     * `OkHttpConfig.config`, the block that `config { }`, `addInterceptor` and `addNetworkInterceptor` build up.
     * The property is `internal` to Ktor, so it is read by reflection: its public JVM getter (`getConfig$<module>`),
     * else its backing field. `null` if neither is found.
     */
    @Suppress("UNCHECKED_CAST")
    private fun configBlock(config: OkHttpConfig): ((OkHttpClient.Builder) -> Unit)? = try {
        val type = OkHttpConfig::class.java
        val getter = type.methods.firstOrNull {
            it.name.startsWith("getConfig$") && it.parameterCount == 0 && Function1::class.java.isAssignableFrom(it.returnType)
        }
        val value = if (getter != null) {
            getter.invoke(config)
        } else {
            type.getDeclaredField("config").apply { isAccessible = true }.get(config)
        }
        value as? (OkHttpClient.Builder) -> Unit
    } catch (e: ReflectiveOperationException) {
        null
    } catch (e: SecurityException) {
        null
    }
}
