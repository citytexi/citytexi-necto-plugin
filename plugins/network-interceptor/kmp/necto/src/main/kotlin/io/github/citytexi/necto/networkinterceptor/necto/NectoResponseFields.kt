package io.github.citytexi.necto.networkinterceptor.necto

import io.github.citytexi.necto.networkinterceptor.CapturedBody
import io.github.citytexi.necto.networkinterceptor.Header

/** The response half of a [nectoRecord] call. */
internal class NectoResponseFields(
    val status: Int?,
    val headers: List<Header>,
    val body: CapturedBody?,
)
