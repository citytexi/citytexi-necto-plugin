package io.github.citytexi.necto.networkinterceptor.internal

import io.github.citytexi.necto.networkinterceptor.BodyChoice
import io.github.citytexi.necto.networkinterceptor.BodyPresence
import io.github.citytexi.necto.networkinterceptor.Header
import io.github.citytexi.necto.networkinterceptor.RequestHead
import io.github.citytexi.necto.networkinterceptor.ResponseHead

/** The heads handed back to the adapter: the original head instance when nothing changed, so adapters can tell "untouched" cheaply. */
internal object CallHeads {
    fun request(call: CallState): RequestHead {
        val original = call.original
        val body = call.request.bodyChoice()
        val headers = call.request.message.headers
        if (isRequestUnchanged(call, headers, body)) return original
        val presence = if (body is BodyChoice.Replaced) BodyPresence.READABLE else original.body
        return original
            .toBuilder()
            .apply {
                this.method = call.method
                this.url = call.url
                this.headers = headers
                this.body = presence
            }.build()
    }

    fun response(
        call: CallState,
        side: Side,
    ): ResponseHead {
        val original = call.originalResponse ?: error("no response head")
        val body = side.bodyChoice()
        val status = side.message.status ?: original.status
        if (isResponseUnchanged(original, side, status, body)) return original
        val presence = if (body is BodyChoice.Replaced) BodyPresence.READABLE else original.body
        return original
            .toBuilder()
            .apply {
                this.status = status
                this.headers = side.message.headers
                this.body = presence
            }.build()
    }

    private fun isRequestUnchanged(
        call: CallState,
        headers: List<Header>,
        body: BodyChoice,
    ): Boolean {
        val original = call.original
        return call.method == original.method && call.url == original.url && headers === original.headers && body === BodyChoice.Unchanged
    }

    private fun isResponseUnchanged(
        original: ResponseHead,
        side: Side,
        status: Int,
        body: BodyChoice,
    ): Boolean = status == original.status && side.message.headers === original.headers && body === BodyChoice.Unchanged
}
