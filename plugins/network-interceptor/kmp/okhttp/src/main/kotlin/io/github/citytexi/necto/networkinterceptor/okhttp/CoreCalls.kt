package io.github.citytexi.necto.networkinterceptor.okhttp

import io.github.citytexi.necto.networkinterceptor.BodyPresence
import io.github.citytexi.necto.networkinterceptor.CallOutcome
import io.github.citytexi.necto.networkinterceptor.CapturedBody
import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import io.github.citytexi.necto.networkinterceptor.RequestDecision
import io.github.citytexi.necto.networkinterceptor.RequestHead
import io.github.citytexi.necto.networkinterceptor.RequestStep
import io.github.citytexi.necto.networkinterceptor.ResponseDecision
import io.github.citytexi.necto.networkinterceptor.ResponseHead
import io.github.citytexi.necto.networkinterceptor.ResponseStep

/**
 * The core's adapter functions (contract section 8) the interceptor uses. An interface so tests can count the calls,
 * `endCall` above all; the app always gets [RealCoreCalls].
 */
internal interface CoreCalls {
    val logger: InterceptorLogger

    suspend fun beginCall(
        callId: String,
        head: RequestHead,
    ): RequestStep

    suspend fun provideRequestBody(
        callId: String,
        body: CapturedBody,
    ): RequestDecision

    suspend fun receiveResponse(
        callId: String,
        head: ResponseHead,
    ): ResponseStep

    suspend fun provideResponseBody(
        callId: String,
        body: CapturedBody,
    ): ResponseDecision

    suspend fun provideResponseBodyUnavailable(
        callId: String,
        presence: BodyPresence,
    ): ResponseDecision

    fun endCall(
        callId: String,
        outcome: CallOutcome,
    )

    fun isPassThrough(token: String): Boolean
}
