package io.github.citytexi.necto.networkinterceptor.internal

import kotlin.coroutines.cancellation.CancellationException

/**
 * Runs code this library does not own (an app-supplied storage, reporter or config block) the way
 * `try { } catch (e: Exception) { }` would: an [Error] or a [CancellationException] still propagates.
 * Parsing that fails with an exception (Base64, JSON, UTF-8 decoding, Ktor `ContentType`) uses it too: a failure
 * there is bad input, while an [Error] or a cancellation still propagates.
 */
internal inline fun <T> runCatchingNonFatal(block: () -> T): Result<T> =
    runCatching(block).onFailure { if (it !is Exception || it is CancellationException) throw it }
