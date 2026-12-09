package io.github.citytexi.necto.networkinterceptor.internal

/**
 * What [RuleFileReader] found on disk. [decoded] is null when there was no file or it could not be used.
 * [readOnly] is true when the stored file must not be overwritten this session.
 */
internal class RuleFileRead(
    val decoded: DecodedStorage?,
    val readOnly: Boolean,
)
