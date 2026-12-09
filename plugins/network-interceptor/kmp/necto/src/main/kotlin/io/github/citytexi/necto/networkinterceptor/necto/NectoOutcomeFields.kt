package io.github.citytexi.necto.networkinterceptor.necto

import io.github.citytexi.necto.networkinterceptor.InterceptedCall

/** How far a call has got, for a [nectoRecord] call. */
internal class NectoOutcomeFields(
    val state: InterceptedCall.State,
    val durationMilliseconds: Long?,
    val errorSummary: String?,
)
