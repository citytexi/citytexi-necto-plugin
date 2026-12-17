package io.github.citytexi.necto.networkinterceptor.konsist

import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Guards the scope the rules run on. If Konsist picks the wrong project root, or a source set moves,
 * the rules would check nothing and pass; these tests fail instead.
 */
class ScopeRulesTest {
    @Test
    fun productionScopeCoversEveryShippedSourceSet() {
        val found = productionFiles().map { moduleOf(it.projectPath) to sourceSetOf(it.projectPath) }.toSet()
        val expected =
            setOf(
                "core" to "commonMain",
                "core" to "androidMain",
                "core" to "iosMain",
                "ktor" to "commonMain",
                "ktor" to "androidMain",
                "ktor" to "iosMain",
                "necto" to "main",
                "okhttp" to "main",
            )
        assertTrue(found.containsAll(expected), "production scope is missing ${expected - found}")
    }

    @Test
    fun projectScopeCoversTestSourceSetsAndScripts() {
        val paths = projectFiles().map { it.relativePath }
        val testSourceSets =
            listOf(
                "core" to "commonTest",
                "core" to "androidUnitTest",
                "core" to "iosTest",
                "ktor" to "commonTest",
                "ktor" to "androidUnitTest",
                "necto" to "test",
                "okhttp" to "test",
            )
        testSourceSets.forEach { (module, sourceSet) ->
            assertTrue(paths.any { it.startsWith("$module/src/$sourceSet/") }, "project scope has no $module/$sourceSet files")
        }
    }

    @Test
    fun sourceFileWalkCoversScriptsAndSkipsBuildOutput() {
        val paths = projectSourceFiles()
        listOf(
            "settings.gradle.kts",
            "core/build.gradle.kts",
            "ktor/build.gradle.kts",
            "necto/build.gradle.kts",
            "okhttp/build.gradle.kts",
        ).forEach {
            assertTrue(it in paths, "source file walk has no $it")
        }
        assertTrue(paths.any { it.startsWith("core/src/commonTest/") }, "source file walk has no core/commonTest files")
        assertTrue(paths.none { isBuildOutput(it) }, "source file walk includes build output")
    }
}
