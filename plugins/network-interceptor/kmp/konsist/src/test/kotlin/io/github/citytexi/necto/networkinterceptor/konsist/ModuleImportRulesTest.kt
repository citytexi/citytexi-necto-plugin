package io.github.citytexi.necto.networkinterceptor.konsist

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Module boundaries: `core` knows no adapter, and the adapters (`ktor`, `necto`, `okhttp`) know only `core`, not each
 * other. An app that uses one adapter must not pull in another. The rule reads imports by package, so it
 * also checks that every module declares packages of its own only.
 */
class ModuleImportRulesTest {
    @Test
    fun forbiddenImportsFlagsChildAndWildcardOnly() {
        assertEquals(
            listOf("$BASE_PACKAGE.ktor.KtorX", "$BASE_PACKAGE.necto.*"),
            forbiddenImports(
                "core",
                listOf("$BASE_PACKAGE.ktor.KtorX", "$BASE_PACKAGE.necto.*", "$BASE_PACKAGE.internal.Engine", "$BASE_PACKAGE.nectox.Y"),
            ),
        )
        assertEquals(emptyList(), forbiddenImports("ktor", listOf("$BASE_PACKAGE.Core", "$BASE_PACKAGE.ktor.X")))
        assertEquals(listOf("$BASE_PACKAGE.ktor.X"), forbiddenImports("necto", listOf("$BASE_PACKAGE.ktor.X")))
        assertEquals(
            listOf("$BASE_PACKAGE.ktor.X", "$BASE_PACKAGE.necto.Y"),
            forbiddenImports("okhttp", listOf("$BASE_PACKAGE.ktor.X", "$BASE_PACKAGE.necto.Y", "$BASE_PACKAGE.Core")),
        )
        assertEquals(listOf("$BASE_PACKAGE.okhttp.X"), forbiddenImports("ktor", listOf("$BASE_PACKAGE.okhttp.X")))
    }

    @Test
    fun modulePackageOwnership() {
        assertTrue(declaresOwnModulePackage("core", BASE_PACKAGE))
        assertTrue(declaresOwnModulePackage("core", "$BASE_PACKAGE.internal"))
        assertFalse(declaresOwnModulePackage("core", "$BASE_PACKAGE.ktor"))
        assertFalse(declaresOwnModulePackage("core", "other.pkg"))
        assertTrue(declaresOwnModulePackage("ktor", "$BASE_PACKAGE.ktor"))
        assertFalse(declaresOwnModulePackage("ktor", "$BASE_PACKAGE.necto.x"))
        assertFalse(declaresOwnModulePackage("ktor", BASE_PACKAGE))
    }

    @Test
    fun everyPublishedModuleIsInTheTables() {
        // A module missing from the tables would skip this rule silently; adding a module must add its entries.
        val modules = productionFiles().map { moduleOf(it.projectPath) }.toSet()
        assertEquals(modules, MODULE_PACKAGES.keys, "modules with shipped sources must be listed in MODULE_PACKAGES")
        assertEquals(MODULE_PACKAGES.keys, FORBIDDEN_IMPORTS.keys, "FORBIDDEN_IMPORTS must list every module")
    }

    @Test
    fun filesDeclareTheirOwnModulePackage() {
        val violations =
            MODULE_PACKAGES.keys.flatMap { module ->
                val files = productionFiles().filter { moduleOf(it.projectPath) == module }
                assertTrue(files.isNotEmpty(), "no $module sources found, scope is wrong")
                files
                    .filterNot { declaresOwnModulePackage(module, it.packagee?.name.orEmpty()) }
                    .map { violation(it, "package ${it.packagee?.name}") }
            }
        assertTrue(violations.isEmpty(), "files declare another module's package:\n${violations.joinToString("\n")}")
    }

    @Test
    fun modulesDoNotImportForbiddenModules() {
        val violations =
            FORBIDDEN_IMPORTS.keys.flatMap { module ->
                val files = productionFiles().filter { moduleOf(it.projectPath) == module }
                assertTrue(files.isNotEmpty(), "no $module sources found, scope is wrong")
                files.flatMap { file ->
                    forbiddenImports(module, file.imports.map { it.name }).map { violation(file, it) }
                }
            }
        assertTrue(violations.isEmpty(), "modules import packages they must not know:\n${violations.joinToString("\n")}")
    }
}

/** Root package of each published module. Add a module here and to [FORBIDDEN_IMPORTS] when one is added. */
internal val MODULE_PACKAGES: Map<String, String> =
    mapOf(
        "core" to BASE_PACKAGE,
        "ktor" to "$BASE_PACKAGE.ktor",
        "necto" to "$BASE_PACKAGE.necto",
        "okhttp" to "$BASE_PACKAGE.okhttp",
    )

/** Packages each module's shipped sources must not import. */
internal val FORBIDDEN_IMPORTS: Map<String, List<String>> =
    mapOf(
        "core" to listOf("$BASE_PACKAGE.ktor", "$BASE_PACKAGE.necto", "$BASE_PACKAGE.okhttp"),
        "ktor" to listOf("$BASE_PACKAGE.necto", "$BASE_PACKAGE.okhttp"),
        "necto" to listOf("$BASE_PACKAGE.ktor", "$BASE_PACKAGE.okhttp"),
        "okhttp" to listOf("$BASE_PACKAGE.ktor", "$BASE_PACKAGE.necto"),
    )

/** The [imports] of a [module] file that fall in a package the module must not know. */
internal fun forbiddenImports(
    module: String,
    imports: List<String>,
): List<String> {
    val forbidden = FORBIDDEN_IMPORTS[module].orEmpty()
    return imports.filter { import -> forbidden.any { isInPackage(import, it) } }
}

/**
 * True when [pkg] lies in [module]'s own package and not in a more specific package of another module
 * (`core` owns the base package but not `...ktor` or `...necto`).
 */
internal fun declaresOwnModulePackage(
    module: String,
    pkg: String,
): Boolean {
    val own = MODULE_PACKAGES.getValue(module)
    val inMoreSpecificModule =
        MODULE_PACKAGES
            .filterKeys { it != module }
            .values
            .any { other -> other.length > own.length && isInPackage(pkg, other) }
    return isInPackage(pkg, own) && !inMoreSpecificModule
}
