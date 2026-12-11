package io.github.citytexi.necto.networkinterceptor.konsist

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.declaration.KoFileDeclaration
import com.lemonappdev.konsist.api.provider.KoAnnotationProvider
import com.lemonappdev.konsist.api.provider.KoNameProvider
import com.lemonappdev.konsist.api.provider.modifier.KoVisibilityModifierProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Declarations in an `internal` package (`...networkinterceptor.internal`, and any `.internal` package a
 * module adds later) are not public API. A public one would ship in the artifact and could not be removed
 * without breaking apps that started using it. `@PublishedApi internal` counts as public: inline functions
 * bake it into the app's binary.
 */
class InternalVisibilityRulesTest {
    @Test
    fun internalPackageDetection() {
        assertTrue(isInternalPackage("$BASE_PACKAGE.internal"))
        assertTrue(isInternalPackage("$BASE_PACKAGE.internal.x"))
        assertTrue(isInternalPackage("$BASE_PACKAGE.ktor.internal.x"))
        assertFalse(isInternalPackage(BASE_PACKAGE))
        assertFalse(isInternalPackage("$BASE_PACKAGE.internalx"))
        assertFalse(isInternalPackage("other.internal"))
    }

    @Test
    fun publicTopLevelDeclarationsFixture() {
        // Konsist scopes only files that exist when it first scans the project, so the fixture is committed.
        val file = Konsist.scopeFromFile("konsist/src/fixture/kotlin/InternalVisibilityFixture.kt").files.single()
        assertEquals(listOf("D", "E", "H", "I", "f", "g"), publicTopLevelDeclarations(file).sorted())
    }

    @Test
    fun internalPackageDeclarationsAreNotPublic() {
        val files = productionFiles().filter { isInternalPackage(it.packagee?.name.orEmpty()) }
        assertTrue(files.isNotEmpty(), "no internal-package sources found, scope is wrong")
        val violations = files.flatMap { file -> publicTopLevelDeclarations(file).map { violation(file, it) } }
        assertTrue(
            violations.isEmpty(),
            "declarations in internal packages must be internal or private:\n${violations.joinToString("\n")}",
        )
    }
}

/** True for a package below [BASE_PACKAGE] with an `internal` segment (`...internal`, `...ktor.internal.x`). */
internal fun isInternalPackage(pkg: String): Boolean =
    isInPackage(pkg, BASE_PACKAGE) && pkg.removePrefix(BASE_PACKAGE).split('.').contains("internal")

/**
 * Names of the top-level declarations in [file] that are public API: no `internal` or `private` modifier,
 * or `@PublishedApi`. Nested declarations are not checked; an internal parent already bounds them.
 */
internal fun publicTopLevelDeclarations(file: KoFileDeclaration): List<String> {
    val declarations: List<Any> =
        file.classes(includeNested = false, includeLocal = false) +
            file.interfaces(includeNested = false) +
            file.objects(includeNested = false) +
            file.functions(includeNested = false, includeLocal = false) +
            file.properties(includeNested = false) +
            file.typeAliases
    return declarations
        .filter { isPublicApi(it) }
        .map { (it as KoNameProvider).name }
}

private fun isPublicApi(declaration: Any): Boolean {
    val visibility = declaration as KoVisibilityModifierProvider
    val hidden = visibility.hasInternalModifier || visibility.hasPrivateModifier
    return !hidden || (declaration as KoAnnotationProvider).hasAnnotationWithName("PublishedApi", "kotlin.PublishedApi")
}
