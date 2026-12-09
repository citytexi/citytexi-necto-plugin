package io.github.citytexi.necto.networkinterceptor.internal

/** One code point of [text]: its first char at [index], [length] chars long (2 for a surrogate pair, else 1). */
internal class CodePointCursor(
    val text: String,
    val index: Int,
    val length: Int,
)
