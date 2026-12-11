// Fixture for FacadeNameRulesTest. Not compiled. A `-` is no Java identifier character: the compiler turns it into
// `_` (checked against kotlinc 2.0.21 output), so the default facade is `Kebab_caseKt`. No violation.
@file:JvmName("Kebab_caseKt")

package io.github.citytexi.necto.networkinterceptor.fixture

public fun kebabCase(): Int = 1
