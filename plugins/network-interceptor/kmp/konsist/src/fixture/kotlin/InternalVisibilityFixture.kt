// Fixture for InternalVisibilityRulesTest. Not compiled: `src/fixture` is no source set, and its source set
// name does not ship, so the rules on shipped code skip it. Expected public API: D, E, H, I, f, g.
package io.github.citytexi.necto.networkinterceptor.internal

internal class A {
    public fun member(): Int = 1

    public class Nested
}

private fun b(): Int = 1

internal expect fun c(): Int

private val d0 = 1

class D

public object E

@PublishedApi internal fun f(): Int = 1

public val g: Int = 1

public typealias H = Int

interface I

// Local declarations are not top-level: neither the class nor the variable is public API.
private fun withLocals(): Int {
    data class LocalData(
        val x: Int,
    )

    val localValue = LocalData(1)
    return localValue.x
}
