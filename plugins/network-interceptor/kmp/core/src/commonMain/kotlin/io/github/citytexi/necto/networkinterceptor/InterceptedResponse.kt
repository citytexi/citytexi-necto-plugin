package io.github.citytexi.necto.networkinterceptor

/** The response side of an [InterceptedCall]: the values the app saw, after rules. Absent in a STARTED report. */
internal class InterceptedResponse(
    val status: Int?,
    val headers: List<Header>,
    val body: CapturedBody?,
)
