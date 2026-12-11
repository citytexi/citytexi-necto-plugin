package io.github.citytexi.necto.networkinterceptor.konsist

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.declaration.KoFileDeclaration
import com.lemonappdev.konsist.api.provider.KoAnnotationProvider
import com.lemonappdev.konsist.api.provider.modifier.KoVisibilityModifierProvider
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A shipped file with a public top-level function or property pins its JVM facade class with
 * `@file:JvmName("<File>Kt")` (`@file:kotlin.jvm.JvmName` in common code), the name the compiler would give it
 * anyway. Java and compiled callers reach those declarations through that class, so it must not follow a later
 * rename or move of the file. Rule text: `.claude/rules/one-type-per-file.md`.
 *
 * The value must be the default name, not a free one: Kotlin/Native names the Swift class after the file
 * (`<File>Kt`), so both platforms keep one name. `@PublishedApi internal` counts as public, inline callers
 * compile it into their own binary.
 */
class FacadeNameRulesTest {
    @Test
    fun defaultFacadeNames() {
        assertEquals("PinnedKt", defaultFacadeName(fixture("Pinned.kt")))
        assertEquals("Platformed_iosKt", defaultFacadeName(fixture("Platformed.ios.kt")))
        assertEquals("Kebab_caseKt", defaultFacadeName(fixture("kebab-case.kt")))
        assertEquals("_1digitKt", defaultFacadeName(fixture("1digit.kt")))
    }

    /**
     * Expected values are the class files kotlinc 2.0.21 wrote for files of these names. Check them again when the
     * Kotlin version (`libs.versions.kotlin`) changes: nothing here follows the compiler on its own.
     */
    @Test
    fun facadeNamesFollowTheCompiler() {
        assertEquals("A_bKt", defaultFacadeName("a b.kt"))
        assertEquals("X_yKt", defaultFacadeName("x\$y.kt"))
        assertEquals("_underKt", defaultFacadeName("_under.kt"))
        assertEquals("\u00c9coleKt", defaultFacadeName("\u00e9cole.kt"))
        assertEquals("SSxKt", defaultFacadeName("\u00dfx.kt"))
        assertEquals("_arabicdigitKt", defaultFacadeName("\u0661arabicdigit.kt"))
    }

    @Test
    fun facadeFixtures() {
        assertNull(facadeNameViolation(fixture("Pinned.kt")))
        assertNull(facadeNameViolation(fixture("Platformed.ios.kt")))
        assertNull(facadeNameViolation(fixture("InternalOnly.kt")))
        assertNull(facadeNameViolation(fixture("kebab-case.kt")))
        assertNull(facadeNameViolation(fixture("1digit.kt")))
        val unpinned = assertNotNull(facadeNameViolation(fixture("Unpinned.kt")))
        assertTrue(unpinned.startsWith("konsist/src/fixture/kotlin/jvmname/Unpinned.kt: "), unpinned)
        val wrong = assertNotNull(facadeNameViolation(fixture("WrongName.kt")))
        assertTrue(wrong.contains("Something") && wrong.contains("WrongNameKt"), wrong)
        assertNotNull(facadeNameViolation(fixture("PublishedInline.kt")))
    }

    @Test
    fun productionFacadesArePinned() {
        val files = productionFiles()
        assertTrue(files.isNotEmpty(), "no production sources found, scope is wrong")
        val violations = files.mapNotNull { facadeNameViolation(it) }
        assertTrue(
            violations.isEmpty(),
            "files with public top-level functions or properties need @file:JvmName(\"<File>Kt\"):\n" +
                violations.joinToString("\n"),
        )
    }
}

private fun fixture(name: String): KoFileDeclaration = Konsist.scopeFromFile("konsist/src/fixture/kotlin/jvmname/$name").files.single()

/** The facade class name the JVM compiler gives [file]: `Foo.kt` gives `FooKt`, `Foo.ios.kt` gives `Foo_iosKt`. */
internal fun defaultFacadeName(file: KoFileDeclaration): String = defaultFacadeName(file.name)

/**
 * [defaultFacadeName] for a bare file name, computed as kotlinc 2.0.21 does (`NameUtils.getPackagePartClassNamePrefix`):
 * every character other than a letter or an ASCII digit becomes `_` (so `Foo.ios` gives `Foo_ios`, `a-b` gives
 * `a_b`), then a name that cannot start a Java identifier gets a leading `_` (`1x` gives `_1x`), else its first
 * character is upper-cased (`ß` gives `SS`).
 */
internal fun defaultFacadeName(fileName: String): String {
    val sanitized = fileName.removeSuffix(".kt").replace(NON_IDENTIFIER_CHARACTER, "_")
    val prefix =
        when {
            sanitized.isEmpty() -> "_"
            Character.isJavaIdentifierStart(sanitized[0]) -> sanitized.replaceFirstChar { it.toString().uppercase(Locale.ROOT) }
            else -> "_$sanitized"
        }
    return prefix + "Kt"
}

/** The compiler's `[^\p{L}\p{Digit}]`: `\p{Digit}` is ASCII `0-9` only in Java regex. */
private val NON_IDENTIFIER_CHARACTER = Regex("""[^\p{L}0-9]""")

/** True when [file] has a top-level function or property that is public API (see [FacadeNameRulesTest]). */
internal fun hasPublicTopLevelCallables(file: KoFileDeclaration): Boolean {
    val callables: List<Any> = file.functions(includeNested = false, includeLocal = false) + file.properties(includeNested = false)
    return callables.any { isPublicCallable(it) }
}

/** The value of the file's `@file:JvmName` (or `@file:kotlin.jvm.JvmName`, as common code must write it), or null. */
internal fun pinnedFacadeName(file: KoFileDeclaration): String? =
    file.annotations
        .firstOrNull { it.name == "JvmName" || it.name == "kotlin.jvm.JvmName" || it.fullyQualifiedName == "kotlin.jvm.JvmName" }
        ?.arguments
        ?.firstOrNull()
        ?.value
        ?.trim('"')

/** Violation text when [file] has public top-level callables and no `@file:JvmName` with its default facade name. */
internal fun facadeNameViolation(file: KoFileDeclaration): String? {
    if (!hasPublicTopLevelCallables(file)) return null
    val expected = defaultFacadeName(file)
    val pinned = pinnedFacadeName(file)
    return when (pinned) {
        expected -> null
        null -> violation(file, "add @file:JvmName(\"$expected\")")
        else -> violation(file, "@file:JvmName(\"$pinned\") must be \"$expected\"")
    }
}

private fun isPublicCallable(declaration: Any): Boolean {
    val visibility = declaration as KoVisibilityModifierProvider
    val hidden = visibility.hasInternalModifier || visibility.hasPrivateModifier
    return !hidden || (declaration as KoAnnotationProvider).hasAnnotationWithName("PublishedApi", "kotlin.PublishedApi")
}
