package io.github.citytexi.necto.networkinterceptor.ktor

import io.ktor.client.engine.HttpClientEngine

// OkHttp engine detection comes with the OkHttp engine support.
internal actual fun engineHasInnerAdapter(engine: HttpClientEngine): Boolean = false
