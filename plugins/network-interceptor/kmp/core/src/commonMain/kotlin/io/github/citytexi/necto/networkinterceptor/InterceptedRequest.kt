package io.github.citytexi.necto.networkinterceptor

/** The request side of an [InterceptedCall]: the values the app sent, after rules. */
internal class InterceptedRequest(
    val method: String,
    val url: String,
    val startedAtMilliseconds: Long,
    val headers: List<Header>,
    val body: CapturedBody?,
)
