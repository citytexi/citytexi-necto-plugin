// Fixture for FacadeNameRulesTest. Not compiled. Internal and private callables are no public API: no violation.
package io.github.citytexi.necto.networkinterceptor.fixture

internal fun internalOnly(): Int = 1

private val hidden: Int = 1

public class InternalOnly
