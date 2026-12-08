package io.github.citytexi.necto.networkinterceptor.ktor

import io.ktor.client.engine.HttpClientEngine

// Darwin engine detection is decided with the URLSession adapter; until then no engine has an inner adapter.
internal actual fun engineHasInnerAdapter(engine: HttpClientEngine): Boolean = false
