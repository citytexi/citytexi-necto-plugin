package io.github.citytexi.necto.networkinterceptor.ktor

import io.github.citytexi.necto.networkinterceptor.ConnectionState
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorConfig
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorCore
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorInnerAdapter
import io.github.citytexi.necto.networkinterceptor.PASS_THROUGH_HEADER
import io.github.citytexi.necto.networkinterceptor.RuleStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.Interceptor
import okhttp3.Response
import java.util.concurrent.CopyOnWriteArrayList

// Minimal copies of the commonTest fakes (those are file-private there).

internal class TestConnection : ConnectionState {
    override val isConnected: StateFlow<Boolean> = MutableStateFlow(true)
}

internal class TestStorage : RuleStorage {
    @Volatile var bytes: ByteArray? = null

    override suspend fun read(): ByteArray? = bytes

    override suspend fun write(bytes: ByteArray) {
        this.bytes = bytes
    }
}

/** A core on real time, connected, with no startup wait. Call [close] at the end. */
internal class TestCore {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val core =
        NetworkInterceptorCore(
            storage = TestStorage(),
            connection = TestConnection(),
            config =
                NetworkInterceptorConfig {
                    startupWaitMilliseconds = 0
                    scope = this@TestCore.scope
                },
        )

    suspend fun addRule(rule: String) {
        core.handlers.rulesSet(Json.parseToJsonElement("""{"rule":$rule}"""))
    }

    suspend fun hitCount(id: String): Long {
        val rule =
            core.handlers
                .rulesList(JsonObject(emptyMap()))
                .jsonObject["rules"]!!
                .jsonArray
                .map { it.jsonObject }
                .single { (it["id"] as JsonPrimitive).content == id }
        return (rule["hitCount"] as JsonPrimitive).content.toLong()
    }

    suspend fun lastError(id: String): String? {
        val rule =
            core.handlers
                .rulesList(JsonObject(emptyMap()))
                .jsonObject["rules"]!!
                .jsonArray
                .map { it.jsonObject }
                .single { (it["id"] as JsonPrimitive).content == id }
        return (rule["lastError"] as? JsonObject)?.toString()
    }

    suspend fun lastErrorReason(id: String): String? {
        val rule =
            core.handlers
                .rulesList(JsonObject(emptyMap()))
                .jsonObject["rules"]!!
                .jsonArray
                .map { it.jsonObject }
                .single { (it["id"] as JsonPrimitive).content == id }
        return (rule["lastError"] as? JsonObject)?.let { (it["reason"] as JsonPrimitive).content }
    }

    fun close() = scope.cancel()
}

/**
 * A stand-in for an inner adapter (OkHttp interceptor of #5): always removes the marker header, and records
 * whether the core accepted the token it carried.
 */
internal class FakeInner :
    Interceptor,
    NetworkInterceptorInnerAdapter {
    @Volatile var core: NetworkInterceptorCore? = null
    val seen = CopyOnWriteArrayList<Boolean>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val token = request.header(PASS_THROUGH_HEADER) ?: return chain.proceed(request)
        seen += core?.isPassThrough(token) == true
        return chain.proceed(request.newBuilder().removeHeader(PASS_THROUGH_HEADER).build())
    }
}

/** A rule that matches every request to [base]. */
internal fun modifyRule(
    id: String,
    base: String,
    target: String,
    operations: String,
): String =
    """
    {"id":"$id","enabled":true,"match":{"url":{"type":"glob","value":"$base*"}},
     "action":{"type":"modify","target":"$target","operations":$operations}}
    """.trimIndent()
