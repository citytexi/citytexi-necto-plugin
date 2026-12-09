// Fixture for OneTypePerFileRulesTest. Not compiled.
package io.github.citytexi.necto.networkinterceptor.fixture

class Alpha {
    class Nested

    companion object
}

internal interface Beta

private object Gamma

internal fun make(): Any {
    class Local
    return Local()
}
