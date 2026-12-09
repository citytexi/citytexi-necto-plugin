package io.github.citytexi.necto.networkinterceptor.internal

import kotlinx.serialization.json.JsonObject

/** How a paused call continues (contract section 7). */
internal sealed class PauseResult {
    /** `continue`: the edits are applied over the paused values; null means keep the paused value. */
    class Continue(
        val requestEdit: JsonObject?,
        val responseEdit: JsonObject?,
    ) : PauseResult()

    /** `abort`: the adapter fails the call. */
    object Abort : PauseResult()

    /** The call goes on with the paused values. [reason] is `timeout` or `disconnected`. */
    class Original(
        val reason: String,
    ) : PauseResult()
}
