package io.github.citytexi.necto.networkinterceptor.necto

import im.toss.necto.plugins.NectoNetworkRecord
import im.toss.necto.plugins.NectoNetworkReporting
import io.github.citytexi.necto.networkinterceptor.CallReporter
import io.github.citytexi.necto.networkinterceptor.InterceptedCall

/**
 * Sends the core's reports of rule-hit calls to Necto's Network panel. The core reports a call twice, when it
 * starts and when it ends, with the same id; each becomes one [NectoNetworkRecord].
 */
internal class NectoCallReporter(
    private val reporting: NectoNetworkReporting,
) : CallReporter {
    override fun report(call: InterceptedCall) {
        reporting.report(call.toNectoRecord())
    }
}
