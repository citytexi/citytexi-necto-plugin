package io.github.citytexi.necto.networkinterceptor.internal

import kotlinx.serialization.json.JsonObject

internal class DecodedStorage(
    val formatVersion: Long,
    val rules: List<StoredRule>,
    /** Unknown top-level fields, kept verbatim. */
    val extra: JsonObject,
)
