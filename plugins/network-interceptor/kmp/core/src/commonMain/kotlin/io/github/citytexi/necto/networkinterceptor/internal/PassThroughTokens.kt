package io.github.citytexi.necto.networkinterceptor.internal

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/** Cryptographically secure random bytes from the platform (Android `SecureRandom`, iOS `SecRandomCopyBytes`). */
internal expect fun secureRandomBytes(n: Int): ByteArray

/**
 * One-call-once marker tokens (spec "한 호출 한 번 표식"). The outer adapter gets a token per call and sends it in
 * [io.github.citytexi.necto.networkinterceptor.PASS_THROUGH_HEADER]; the inner adapter asks whether it is valid.
 * A token stays valid, and can be checked any number of times, until the outer call's `endCall`, so redirects
 * and retries inside one call all pass.
 */
internal class PassThroughTokens {
    private val lock = SynchronizedObject()
    private val callByToken = HashMap<String, String>()
    private val tokensByCall = HashMap<String, MutableList<String>>()

    /** 128-bit secure random token as 32 lowercase hex characters. */
    fun issue(callId: String): String {
        val token =
            secureRandomBytes(TOKEN_BYTES).joinToString("") { byte ->
                (byte.toInt() and BYTE_MASK).toString(HEX_RADIX).padStart(HEX_DIGITS_PER_BYTE, '0')
            }
        synchronized(lock) {
            callByToken[token] = callId
            tokensByCall.getOrPut(callId) { mutableListOf() } += token
        }
        return token
    }

    fun isValid(token: String): Boolean = synchronized(lock) { token in callByToken }

    fun release(callId: String) {
        synchronized(lock) { tokensByCall.remove(callId)?.forEach { callByToken.remove(it) } }
    }

    private companion object {
        const val TOKEN_BYTES = 16
        const val BYTE_MASK = 0xFF
        const val HEX_RADIX = 16
        const val HEX_DIGITS_PER_BYTE = 2
    }
}
