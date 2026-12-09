package io.github.citytexi.necto.networkinterceptor.necto

import android.content.Context
import android.util.Log
import im.toss.necto.plugins.NectoNetworkReporting
import im.toss.necto.sdk.NectoHost
import im.toss.necto.sdk.NectoPlugin
import im.toss.necto.sdk.NectoPluginPanel
import im.toss.necto.sdk.NectoRegistrar
import im.toss.necto.sdk.NectoSDK
import io.github.citytexi.necto.networkinterceptor.ConnectionState
import io.github.citytexi.necto.networkinterceptor.FileRuleStorage
import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorConfig
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorCore
import io.github.citytexi.necto.networkinterceptor.PLUGIN_ID
import io.github.citytexi.necto.networkinterceptor.RuleStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Java resource folder of the packaged panel (`files.txt`, `manifest.json`, `index.html`, ...). */
internal const val PANEL_RESOURCE_ROOT: String = "necto-panels/$PLUGIN_ID"

/**
 * The Network Interceptor as a Necto plugin: rules, breakpoints and the panel, for one app.
 *
 * Add it from a debug source set:
 * ```kotlin
 * NectoAndroid.start(app, listOf(NetworkInterceptorPlugin(app, reporting = networkPlugin)))
 * ```
 * and hand [core] to the HTTP client adapters.
 *
 * Only one plugin with this [id] is registered per app. A second one, or another plugin that registers the same
 * bindings, makes `NectoSDK.register` return `false` and the panel then does not answer: check that return value
 * (or that `NectoSDK.plugins` contains this instance) where you register plugins yourself. Registration logs an
 * error when it detects a binding registered twice.
 *
 * @param config core options. Its `logger` defaults to Logcat here, and its `scope` to a scope this plugin makes.
 * @param reporting where calls that a rule changed are reported (Necto's Network panel, `NectoNetworkPlugin`),
 *   so the panel shows what the app actually received. Null reports nothing. When [config] also has a
 *   `reporter`, both get every report.
 *
 * The constructors are explicit overloads without default arguments, so a later option (added to
 * [NetworkInterceptorConfig]) never changes their signatures.
 *
 * Create one plugin for the app's lifetime. Without `config.scope` the plugin makes its own scope for Necto
 * connection tracking and the core; [close] a plugin you drop so that work ends.
 */
public class NetworkInterceptorPlugin internal constructor(
    storage: RuleStorage,
    connection: (CoroutineScope) -> ConnectionState,
    config: NetworkInterceptorConfig,
    reporting: NectoNetworkReporting?,
    defaultLogger: InterceptorLogger,
) : NectoPlugin,
    AutoCloseable {
    public constructor(context: Context) : this(context, NetworkInterceptorConfig.Default, null)

    public constructor(context: Context, config: NetworkInterceptorConfig) : this(context, config, null)

    public constructor(context: Context, reporting: NectoNetworkReporting?) : this(context, NetworkInterceptorConfig.Default, reporting)

    public constructor(context: Context, config: NetworkInterceptorConfig, reporting: NectoNetworkReporting?) : this(
        storage = FileRuleStorage.default(context),
        connection = { scope -> nectoConnection(NectoSDK.status, { NectoSDK.host }, scope) },
        config = config,
        reporting = reporting,
        defaultLogger = AndroidLogger,
    )

    private val logger: InterceptorLogger = config.logger ?: defaultLogger

    /** The scope this plugin made because none was injected; null when `config.scope` was given. */
    private val ownScope: CoroutineScope? = if (config.scope == null) CoroutineScope(SupervisorJob() + Dispatchers.Default) else null
    private val scope: CoroutineScope = config.scope ?: ownScope!!

    public val core: NetworkInterceptorCore =
        NetworkInterceptorCore(
            storage = storage,
            connection = connection(scope),
            config =
                config
                    .toBuilder()
                    .apply {
                        logger = this@NetworkInterceptorPlugin.logger
                        scope = this@NetworkInterceptorPlugin.scope
                        reporter = combinedReporter(config.reporter, reporting?.let(::NectoCallReporter))
                    }.build(),
        )

    override val id: String = PLUGIN_ID

    override val panel: NectoPluginPanel =
        NectoPluginPanel.resources(
            PANEL_RESOURCE_ROOT,
            NetworkInterceptorPlugin::class.java.classLoader!!,
        )

    /**
     * Cancels the scope this plugin made for itself (when `config.scope` is null): Necto connection tracking and
     * the core's background work end, and the core then behaves as described for a cancelled scope in
     * [NetworkInterceptorConfig.scope]. An injected scope belongs to the caller and is left running. Safe to call
     * more than once.
     */
    override fun close() {
        core.close()
        ownScope?.cancel()
    }

    override fun register(necto: NectoRegistrar) {
        registerOperations(core, packagedManifest(), RegistrarSink(necto, logger))
    }

    /** The schemas come from the packaged manifest, the same file the panel ships, so they cannot drift apart. */
    private fun packagedManifest(): JsonObject {
        val path = "$PANEL_RESOURCE_ROOT/manifest.json"
        val text =
            NetworkInterceptorPlugin::class.java.classLoader!!
                .getResourceAsStream(path)
                ?.use { it.readBytes().decodeToString() }
        if (text == null) {
            logger.log(InterceptorLogger.Level.ERROR, "packaged panel manifest $path is missing")
            throw IllegalStateException("packaged panel manifest $path is missing")
        }
        return Json.parseToJsonElement(text).jsonObject
    }
}

/** Connected while Necto has a host attached; re-read on every [status] change. */
internal fun nectoConnection(
    status: StateFlow<NectoSDK.Status>,
    host: () -> NectoHost?,
    scope: CoroutineScope,
): ConnectionState {
    val connected = status.map { host() != null }.stateIn(scope, SharingStarted.Eagerly, host() != null)
    return object : ConnectionState {
        override val isConnected: StateFlow<Boolean> = connected
    }
}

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
