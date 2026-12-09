package io.github.citytexi.necto.networkinterceptor.konsist

import com.lemonappdev.konsist.api.Konsist
import com.lemonappdev.konsist.api.declaration.KoFileDeclaration
import java.io.File

/** Base package of every published module. */
internal const val BASE_PACKAGE = "io.github.citytexi.necto.networkinterceptor"

/**
 * True when [name] is [pkg] itself or lies below it; `necto` never matches `nectox`. A trailing `.*`
 * (wildcard import) is dropped first, so `pkg.*` counts as an import of [pkg].
 */
internal fun isInPackage(
    name: String,
    pkg: String,
): Boolean {
    val bare = name.removeSuffix(".*")
    return bare == pkg || bare.startsWith("$pkg.")
}

/**
 * True for files under a module build directory or a hidden directory (`.gradle`, `.kotlin`). Only the
 * directories before `src` are checked, so a source package named `build` (`src/.../build/A.kt`) still counts.
 */
internal fun isBuildOutput(projectPath: String): Boolean {
    val directories = segments(projectPath).dropLast(1)
    val src = directories.indexOf("src")
    val moduleDirectories = if (src < 0) directories else directories.subList(0, src)
    return moduleDirectories.any { it == "build" || it.startsWith(".") }
}

/** Module of the file: the first directory below the project root (`core`, `ktor`, `necto`, `konsist`). */
internal fun moduleOf(projectPath: String): String = segments(projectPath).first()

/** Source set of the file: the directory right after `src`, or null outside `src` (build scripts). */
internal fun sourceSetOf(projectPath: String): String? {
    val parts = segments(projectPath)
    val src = parts.indexOf("src")
    return if (src < 0) null else parts.getOrNull(src + 1)
}

/** Source sets that ship: Android `main` and every KMP `<target>Main` (`commonMain`, `androidMain`, `iosMain`, ...). */
internal fun isProductionSourceSet(sourceSet: String?): Boolean = sourceSet == "main" || sourceSet?.endsWith("Main") == true

/** Every Kotlin file Konsist sees in the project, build output and hidden directories excluded. */
internal fun projectFiles(): List<KoFileDeclaration> =
    Konsist
        .scopeFromProject()
        .files
        .filterNot { isBuildOutput(it.projectPath) }

/** Files of the source sets that ship in the published artifacts. */
internal fun productionFiles(): List<KoFileDeclaration> = projectFiles().filter { isProductionSourceSet(sourceSetOf(it.projectPath)) }

/** Project-relative path without a leading slash, the one form violation messages use. */
internal fun relativePath(projectPath: String): String = projectPath.trimStart('/')

/** Project-relative path of this file, see [relativePath]. */
internal val KoFileDeclaration.relativePath: String get() = relativePath(projectPath)

/** Violation message for [file]: its project-relative path, then [detail]. */
internal fun violation(
    file: KoFileDeclaration,
    detail: String,
): String = "${file.relativePath}: $detail"

/** Project root (the directory holding `settings.gradle.kts`), as Konsist resolved it from [files]. */
internal fun projectRoot(files: List<KoFileDeclaration> = projectFiles()): File {
    check(files.isNotEmpty()) { "Konsist found no Kotlin files under the project, scope is wrong" }
    val file = files.first()
    return File(file.path.removeSuffix(file.projectPath))
}

/**
 * Every `.kt` and `.kts` file below [projectRoot], as project-relative paths without a leading slash,
 * build output and hidden directories excluded. Konsist's scope holds `.kt` files only; build scripts
 * are read from here.
 */
internal fun projectSourceFiles(): List<String> {
    val root = projectRoot()
    return root
        .walk()
        .onEnter { it == root || !isBuildOutput("${it.relativeTo(root).invariantSeparatorsPath}/file") }
        .filter { it.isFile && (it.extension == "kt" || it.extension == "kts") }
        .map { it.relativeTo(root).invariantSeparatorsPath }
        .toList()
}

private fun segments(projectPath: String): List<String> = relativePath(projectPath).split('/')
