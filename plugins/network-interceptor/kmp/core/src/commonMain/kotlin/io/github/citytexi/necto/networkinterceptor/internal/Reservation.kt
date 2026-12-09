package io.github.citytexi.necto.networkinterceptor.internal

/** A claim on one application of a rule (contract section 6). Valid only for the rule instance that issued it. */
internal sealed class Reservation(
    val ruleId: String,
    internal val generation: Long,
) {
    /** The rule has no `remaining`: consuming only counts the hit. */
    class Unlimited internal constructor(
        ruleId: String,
        generation: Long,
    ) : Reservation(ruleId, generation)

    class Limited internal constructor(
        ruleId: String,
        generation: Long,
    ) : Reservation(ruleId, generation)
}
