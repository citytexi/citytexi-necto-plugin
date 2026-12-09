package io.github.citytexi.necto.networkinterceptor.ktor

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import io.ktor.client.engine.okhttp.OkHttp
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EngineInspectionTest {
    @Test fun preconfiguredWithInnerAdapterIsDetected() {
        val okHttp = OkHttpClient.Builder().addInterceptor(FakeInner()).build()
        HttpClient(OkHttp) { engine { preconfigured = okHttp } }.use {
            assertTrue(engineHasInnerAdapter(it.engine))
        }
    }

    @Test fun configInterceptorWithInnerAdapterIsDetected() {
        HttpClient(OkHttp) { engine { config { addInterceptor(FakeInner()) } } }.use {
            assertTrue(engineHasInnerAdapter(it.engine))
        }
        HttpClient(OkHttp) { engine { addInterceptor(FakeInner()) } }.use {
            assertTrue(engineHasInnerAdapter(it.engine))
        }
    }

    @Test fun okHttpWithoutInnerAdapterIsNotDetected() {
        val plain = Interceptor { chain -> chain.proceed(chain.request()) }
        val okHttp = OkHttpClient.Builder().addInterceptor(plain).build()
        HttpClient(OkHttp) {
            engine {
                preconfigured = okHttp
                addInterceptor(plain)
            }
        }.use {
            assertFalse(engineHasInnerAdapter(it.engine))
        }
        HttpClient(OkHttp).use { assertFalse(engineHasInnerAdapter(it.engine)) }
    }

    @Test fun configBlockThatThrowsIsTreatedAsNoInnerAdapter() {
        HttpClient(OkHttp) { engine { config { throw IllegalStateException("boom") } } }.use {
            assertFalse(engineHasInnerAdapter(it.engine))
        }
    }

    @Test fun otherEngineIsNotDetected() {
        HttpClient(MockEngine { respondOk() }).use {
            assertFalse(engineHasInnerAdapter(it.engine))
        }
    }
}
