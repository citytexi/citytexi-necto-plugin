package io.github.citytexi.necto.networkinterceptor.konsist

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.declaration.KoFileDeclaration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * One non-private top-level class, interface or object per file, and a file named after its only type.
 * Rule text: `.claude/rules/one-type-per-file.md`.
 *
 * The name rule is skipped when the file keeps a non-private top-level function or property. `internal`
 * and `expect` ones count too: both make the compiler emit a facade class (`XxxKt`) named after the file,
 * so renaming the file would rename that class.
 */
class OneTypePerFileRulesTest {
    @Test
    fun countFixture() {
        val file = fixture("CountFixture.kt")
        assertEquals(listOf("Alpha", "Beta"), topLevelTypes(file).sorted())
        val message = assertNotNull(typeCountViolation(file))
        assertTrue(message.startsWith("konsist/src/fixture/kotlin/onetypeperfile/CountFixture.kt: "), message)
    }

    @Test
    fun nameFixtures() {
        val message = assertNotNull(fileNameViolation(fixture("NameNoCallables.kt")))
        assertTrue(message.startsWith("konsist/src/fixture/kotlin/onetypeperfile/NameNoCallables.kt: "), message)
        assertNotNull(fileNameViolation(fixture("NamePrivateOnly.kt")))
        assertNull(fileNameViolation(fixture("NameInternalFun.kt")))
        assertNull(fileNameViolation(fixture("NameExpectFun.kt")))
        assertNull(fileNameViolation(fixture("NameInternalProperty.kt")))
        assertNull(fileNameViolation(fixture("Matching.kt")))
        assertNull(fileNameViolation(fixture("Platformed.android.kt")))
        assertEquals("Platformed", baseFileName(fixture("Platformed.android.kt")))
        assertNull(typeCountViolation(fixture("Matching.kt")))
    }

    @Test
    fun zeroTypeFixture() {
        val file = fixture("NoTypes.kt")
        assertEquals(emptyList(), topLevelTypes(file))
        assertNull(typeCountViolation(file))
        assertNull(fileNameViolation(file))
    }

    @Test
    fun productionFilesHaveAtMostOneTopLevelType() {
        val files = productionFiles()
        assertTrue(files.isNotEmpty(), "no production sources found, scope is wrong")
        val violations = files.mapNotNull { typeCountViolation(it) }
        assertTrue(violations.isEmpty(), "one non-private top-level type per file:\n${violations.joinToString("\n")}")
    }

    @Test
    fun singleTypeFilesAreNamedAfterTheType() {
        val violations = productionFiles().mapNotNull { fileNameViolation(it) }
        assertTrue(violations.isEmpty(), "file name must match its only top-level type:\n${violations.joinToString("\n")}")
    }
}

private fun fixture(name: String): KoFileDeclaration =
    Konsist.scopeFromFile("konsist/src/fixture/kotlin/onetypeperfile/$name").files.single()

/** Names of the non-private top-level classes, interfaces and objects of [file]. */
internal fun topLevelTypes(file: KoFileDeclaration): List<String> =
    file.classes(includeNested = false, includeLocal = false).filterNot { it.hasPrivateModifier }.map { it.name } +
        file.interfaces(includeNested = false).filterNot { it.hasPrivateModifier }.map { it.name } +
        file.objects(includeNested = false).filterNot { it.hasPrivateModifier }.map { it.name }

/** True when [file] has a non-private top-level function or property (`internal` and `expect` included). */
internal fun hasTopLevelCallables(file: KoFileDeclaration): Boolean =
    file.functions(includeNested = false, includeLocal = false).any { !it.hasPrivateModifier } ||
        file.properties(includeNested = false).any { !it.hasPrivateModifier }

/** File name without extensions: `Platformed.android.kt` gives `Platformed`. */
internal fun baseFileName(file: KoFileDeclaration): String = file.name.substringBefore('.')

/** Violation text when [file] holds two or more non-private top-level types, else null. */
internal fun typeCountViolation(file: KoFileDeclaration): String? {
    val types = topLevelTypes(file)
    return if (types.size >= 2) violation(file, types.joinToString()) else null
}

/** Violation text when [file] has one type, no top-level callables, and a name that differs from the type. */
internal fun fileNameViolation(file: KoFileDeclaration): String? {
    val types = topLevelTypes(file)
    val base = baseFileName(file)
    val type = types.singleOrNull()
    return if (type != null && !hasTopLevelCallables(file) && base != type) {
        violation(file, "file name $base != type $type")
    } else {
        null
    }
}
