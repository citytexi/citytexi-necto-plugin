// Test-only module: Konsist rules over the sources of every module. Not published.
plugins {
    // No version: the root project already puts the Kotlin Gradle plugin (libs.versions.kotlin) on the classpath.
    kotlin("jvm")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    testImplementation(kotlin("test"))
    testImplementation(libs.konsist)
}

// Konsist reads source files directly, which Gradle does not see. Declare them as inputs so
// :konsist:test re-runs (and misses the build cache) whenever any project source changes.
tasks.withType<Test>().configureEach {
    val root = rootProject.layout.projectDirectory
    inputs
        .files(
            root.asFileTree.matching {
                include("**/src/**/*.kt", "**/*.kts")
                // Module build directories only (root, core, ktor/x, ...). A `**/build/**` pattern
                // would also drop source packages such as io/x/build/.
                exclude("build/**", "*/build/**", "*/*/build/**", "*/*/*/build/**")
                exclude("**/.gradle/**", "**/.kotlin/**")
            },
        ).withPathSensitivity(PathSensitivity.RELATIVE)
        .withPropertyName("projectSources")
}
