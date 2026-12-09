package io.github.citytexi.necto.networkinterceptor.ktor

import io.github.citytexi.necto.networkinterceptor.RequestDecision
import io.github.citytexi.necto.networkinterceptor.RequestHead

/**
 * What the request stage knows when the core decides to proceed: the head the app made ([original]), the core's
 * [decision], and the captured body, if the core asked for it.
 */
internal class PreparedRequest(
    val original: RequestHead,
    val decision: RequestDecision.Proceed,
    val capture: KtorBodies.Capture?,
)
