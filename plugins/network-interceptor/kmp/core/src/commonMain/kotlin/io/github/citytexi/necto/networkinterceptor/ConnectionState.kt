package io.github.citytexi.necto.networkinterceptor

import kotlinx.coroutines.flow.StateFlow

public interface ConnectionState {
    public val isConnected: StateFlow<Boolean>
}
