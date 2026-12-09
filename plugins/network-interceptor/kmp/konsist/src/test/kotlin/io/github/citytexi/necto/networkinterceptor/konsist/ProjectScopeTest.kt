package io.github.citytexi.necto.networkinterceptor.konsist

import com.lemonappdev.konsist.api.Konsist
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProjectScopeTest {
    @Test
    fun isInPackageMatchesSelfChildrenAndWildcard() {
        assertTrue(isInPackage("a.b.necto", "a.b.necto"))
        assertTrue(isInPackage("a.b.necto.X", "a.b.necto"))
        assertTrue(isInPackage("a.b.necto.*", "a.b.necto"))
        assertFalse(isInPackage("a.b.nectox.X", "a.b.necto"))
        assertFalse(isInPackage("a.b.nectox.*", "a.b.necto"))
    }

    @Test
    fun sourceSetIsTheSegmentAfterSrc() {
        assertEquals("commonMain", sourceSetOf("/core/src/commonMain/kotlin/A.kt"))
        assertEquals("main", sourceSetOf("/necto/src/main/kotlin/A.kt"))
        assertNull(sourceSetOf("/settings.gradle.kts"))
        assertNull(sourceSetOf("/core/build.gradle.kts"))
    }

    @Test
    fun productionSourceSets() {
        listOf("main", "commonMain", "androidMain", "iosMain").forEach { assertTrue(isProductionSourceSet(it), it) }
        listOf("commonTest", "androidUnitTest", "iosTest", "test", null).forEach {
            assertFalse(isProductionSourceSet(it), "$it")
        }
    }

    @Test
    fun buildOutputExcludesModuleBuildDirsOnly() {
        assertTrue(isBuildOutput("/core/build/generated/A.kt"))
        assertTrue(isBuildOutput("/build/A.kt"))
        assertTrue(isBuildOutput("/.gradle/x/A.kts"))
        assertTrue(isBuildOutput("/core/.kotlin/A.kt"))
        assertFalse(isBuildOutput("/core/src/commonMain/kotlin/io/x/build/A.kt"))
        assertFalse(isBuildOutput("/core/build.gradle.kts"))
        assertFalse(isBuildOutput("/settings.gradle.kts"))
    }

    @Test
    fun moduleIsFirstSegment() {
        assertEquals("core", moduleOf("/core/src/commonMain/kotlin/A.kt"))
        assertEquals("necto", moduleOf("necto/src/main/kotlin/A.kt"))
    }

    @Test
    fun relativePathDropsLeadingSlash() {
        assertEquals("core/src/commonMain/kotlin/A.kt", relativePath("/core/src/commonMain/kotlin/A.kt"))
        assertEquals("core/src/commonMain/kotlin/A.kt", relativePath("core/src/commonMain/kotlin/A.kt"))
    }

    @Test
    fun projectRootFailsWithCauseWhenScopeIsEmpty() {
        val e = assertFailsWith<IllegalStateException> { projectRoot(emptyList()) }
        assertEquals("Konsist found no Kotlin files under the project, scope is wrong", e.message)
    }

    @Test
    fun violationPrefixesRelativePath() {
        val file = Konsist.scopeFromFile("konsist/src/fixture/kotlin/onetypeperfile/Matching.kt").files.single()
        assertEquals("konsist/src/fixture/kotlin/onetypeperfile/Matching.kt: detail", violation(file, "detail"))
    }
}
