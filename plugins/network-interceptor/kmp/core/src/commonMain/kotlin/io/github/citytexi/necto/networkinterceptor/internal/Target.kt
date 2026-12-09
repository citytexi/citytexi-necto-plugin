package io.github.citytexi.necto.networkinterceptor.internal

/** Which message a stage works on. [wire] is the contract's `target` value. */
internal enum class Target(
    val wire: String,
) {
    REQUEST("request"),
    RESPONSE("response"),
}
