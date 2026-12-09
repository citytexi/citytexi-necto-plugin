package io.github.citytexi.necto.networkinterceptor.ktor

import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorCore

public class NetworkInterceptorKtorConfig {
    /** The interceptor core. `null` (for example in a release build) makes the plugin do nothing. */
    public var core: NetworkInterceptorCore? = null
}
