package io.github.citytexi.necto.networkinterceptor.internal

import java.security.SecureRandom

private val secureRandom = SecureRandom()

internal actual fun secureRandomBytes(n: Int): ByteArray = ByteArray(n).also { secureRandom.nextBytes(it) }
