package io.github.citytexi.necto.networkinterceptor.ktor

import io.ktor.client.engine.HttpClientEngine

/**
 * Whether an inner adapter ([io.github.citytexi.necto.networkinterceptor.NetworkInterceptorInnerAdapter]) sits in
 * [engine]'s own chain (spec "한 호출 한 번 표식"). Checked once when the plugin is installed. Only then does the
 * plugin add [io.github.citytexi.necto.networkinterceptor.PASS_THROUGH_HEADER] to the requests it sends on.
 * Unknown engines answer `false`.
 */
internal expect fun engineHasInnerAdapter(engine: HttpClientEngine): Boolean
