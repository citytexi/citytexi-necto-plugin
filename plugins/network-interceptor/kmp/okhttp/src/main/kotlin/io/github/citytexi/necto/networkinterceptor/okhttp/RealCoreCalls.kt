package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.BodyPresence
import io.github.citytexi.necto.networkinterceptor.CallOutcome
import io.github.citytexi.necto.networkinterceptor.CapturedBody
import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorCore
import io.github.citytexi.necto.networkinterceptor.RequestDecision
import io.github.citytexi.necto.networkinterceptor.RequestHead
import io.github.citytexi.necto.networkinterceptor.RequestStep
import io.github.citytexi.necto.networkinterceptor.ResponseDecision
import io.github.citytexi.necto.networkinterceptor.ResponseHead
import io.github.citytexi.necto.networkinterceptor.ResponseStep

/** [CoreCalls] backed by the app's [NetworkInterceptorCore]. */
internal class RealCoreCalls(
    private val core: NetworkInterceptorCore,
) : CoreCalls {
    override val logger: InterceptorLogger get() = core.logger

    override suspend fun beginCall(
        callId: String,
        head: RequestHead,
    ): RequestStep = core.beginCall(callId, head)

    override suspend fun provideRequestBody(
        callId: String,
        body: CapturedBody,
    ): RequestDecision = core.provideRequestBody(callId, body)

    override suspend fun receiveResponse(
        callId: String,
        head: ResponseHead,
    ): ResponseStep = core.receiveResponse(callId, head)

    override suspend fun provideResponseBody(
        callId: String,
        body: CapturedBody,
    ): ResponseDecision = core.provideResponseBody(callId, body)

    override suspend fun provideResponseBodyUnavailable(
        callId: String,
        presence: BodyPresence,
    ): ResponseDecision = core.provideResponseBodyUnavailable(callId, presence)

    override fun endCall(
        callId: String,
        outcome: CallOutcome,
    ): Unit = core.endCall(callId, outcome)

    override fun isPassThrough(token: String): Boolean = core.isPassThrough(token)
}
