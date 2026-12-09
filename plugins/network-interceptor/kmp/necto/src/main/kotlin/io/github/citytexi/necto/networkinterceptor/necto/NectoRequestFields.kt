package io.github.citytexi.necto.networkinterceptor.necto

import io.github.citytexi.necto.networkinterceptor.CapturedBody
import io.github.citytexi.necto.networkinterceptor.Header

/** The request half of a [nectoRecord] call. */
internal class NectoRequestFields(
    val method: String,
    val url: String,
    val startedAtMilliseconds: Long,
    val headers: List<Header>,
    val body: CapturedBody?,
)
