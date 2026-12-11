// Fixture for FacadeNameRulesTest. Not compiled. A name that starts with a digit gets a leading `_` from the compiler
// (checked against kotlinc 2.0.21 output), so the default facade is `_1digitKt`. No violation.
@file:JvmName("_1digitKt")

package io.github.citytexi.necto.networkinterceptor.fixture

public fun digit(): Int = 1
