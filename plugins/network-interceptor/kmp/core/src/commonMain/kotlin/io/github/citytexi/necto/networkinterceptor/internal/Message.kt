package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.Header

internal class Message(
    var status: Int?,
    var headers: List<Header>,
    var body: BodyState,
) {
    fun copy(): Message = Message(status, headers, body)
}
