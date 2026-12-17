import groovy.json.JsonSlurper

plugins {
    // Gives the root a `check` task, so `./gradlew check` also runs the root ktlintKotlinScriptCheck below.
    base
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.vanniktech.publish) apply false
    // Applied to the root too, so ktlint also checks build.gradle.kts and settings.gradle.kts here.
    alias(libs.plugins.ktlint)
    alias(libs.plugins.kotlinx.binary.compatibility.validator)
    alias(libs.plugins.detekt) apply false
}

// 버전의 단일 출처: 패널 manifest.json
val panelVersion: String = (JsonSlurper().parse(file("../panel/manifest.json")) as Map<*, *>)["version"] as String

allprojects {
    group = "io.github.citytexi"
    version = panelVersion
}

// Read here: inside subprojects {} the `libs` accessor resolves against the subproject, which has none.
val ktlintPluginId: String =
    libs.plugins.ktlint
        .get()
        .pluginId
val detektPluginId: String =
    libs.plugins.detekt
        .get()
        .pluginId

subprojects {
    // Every module, present and future, is checked by ktlint; rules live in the repository root .editorconfig.
    apply(plugin = ktlintPluginId)

    // Every module, present and future, is analyzed by detekt; overrides live in the repository root config/detekt/detekt.yml.
    apply(plugin = detektPluginId)
    // Lazy: KMP targets declared after `plugins {}` (androidMain, iosMain, ...) add their source sets later.
    // Kotlin source sets only, so non-source folders such as konsist/src/fixture are never analyzed.
    val kotlinSourceDirectories =
        provider {
            extensions
                .findByType<org.jetbrains.kotlin.gradle.dsl.KotlinProjectExtension>()
                ?.sourceSets
                ?.map { it.kotlin.sourceDirectories }
                .orEmpty()
        }
    extensions.configure<io.gitlab.arturbosch.detekt.extensions.DetektExtension> {
        buildUponDefaultConfig = true
        config.setFrom(rootProject.file("../../../config/detekt/detekt.yml"))
        source.setFrom(kotlinSourceDirectories)
    }

    // Type resolution: only detekt's Android variant tasks get a classpath (detekt 1.23.8 marks them EXPERIMENTAL;
    // its metadata and iOS tasks run without one). `check` runs the release variant, the one that is published; the
    // debug variant has the same sources. Test variants stay on the plain `detekt` task above.
    plugins.withId("org.jetbrains.kotlin.multiplatform") {
        val kotlin = extensions.getByType<org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension>()
        kotlin.targets.withType<org.jetbrains.kotlin.gradle.plugin.mpp.KotlinAndroidTarget>().configureEach {
            val target = this
            compilations.matching { it.name == "release" }.configureEach {
                val compilation = this
                val taskName =
                    "detekt" + target.name.replaceFirstChar { it.uppercase() } + compilation.name.replaceFirstChar { it.uppercase() }
                // detekt gives this task only the compilation's own source set (androidMain); add the ones it
                // depends on (commonMain, ...) so shared code is analyzed with the same classpath.
                tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().matching { it.name == taskName }.configureEach {
                    setSource(compilation.allKotlinSourceSets.map { it.kotlin.sourceDirectories })
                }
                tasks.named("check") { dependsOn(taskName) }
            }
        }
    }
    plugins.withId("org.jetbrains.kotlin.android") {
        tasks.named("check") { dependsOn("detektRelease") }
    }
    // The wiring above matches `androidTarget()` only. AGP's KMP library plugin makes a different target type, so the
    // type resolution task would silently drop out of `check`: fail instead until the wiring covers it.
    plugins.withId("com.android.kotlin.multiplatform.library") {
        throw GradleException("$path: detekt type resolution wiring in kmp/build.gradle.kts expects androidTarget(); extend it first")
    }

    // Android single-variant modules (`com.android.library` + `kotlin.android`; `:core` and `:ktor` also apply
    // `com.android.library` but use `kotlin.multiplatform`, which cannot be combined with `kotlin.android`). vanniktech
    // 0.30 would pick AndroidSingleVariantLibrary(publishJavadocJar = true), whose AGP withJavadocJar() runs the Dokka
    // 1.4.32 that AGP hardcodes; its ASM cannot read sealed classes (PermittedSubclasses) on the classpath (#31, #57).
    // Turn AGP javadoc off and publish the same empty javadoc jar vanniktech gives the KMP modules. Maven Central accepts a
    // placeholder javadoc jar: https://central.sonatype.org/publish/requirements/#supply-javadoc-and-sources
    // These callbacks run while the module applies its plugins, before vanniktech's own automatic configuration
    // (AGP finalizeDsl), which then sees the platform is set and skips. A module calling configure(...) itself fails at
    // configuration time, because vanniktech finalizes the platform. Remove this block with #48 (vanniktech 0.36+ Dokka).
    plugins.withId("com.vanniktech.maven.publish") {
        plugins.withId("org.jetbrains.kotlin.android") {
            plugins.withId("com.android.library") {
                extensions.configure<com.vanniktech.maven.publish.MavenPublishBaseExtension> {
                    configure(
                        com.vanniktech.maven.publish.AndroidSingleVariantLibrary(
                            // Same default and override property as vanniktech's automatic configuration.
                            variant = providers.gradleProperty("ANDROID_VARIANT_TO_PUBLISH").getOrElse("release"),
                            sourcesJar = true,
                            publishJavadocJar = false,
                        ),
                    )
                }
                val emptyJavadocJar =
                    tasks.register<com.vanniktech.maven.publish.tasks.JavadocJar>("emptyJavadocJar") {
                        archiveBaseName.set("${project.name}-emptyJavadocJar")
                    }
                extensions.configure<PublishingExtension> {
                    publications.withType<MavenPublication>().configureEach { artifact(emptyJavadocJar) }
                }
            }
        }
    }

    plugins.withId("com.vanniktech.maven.publish") {
        extensions.configure<com.vanniktech.maven.publish.MavenPublishBaseExtension> {
            publishToMavenCentral(com.vanniktech.maven.publish.SonatypeHost.CENTRAL_PORTAL)
            if (providers.gradleProperty("signRelease").isPresent) signAllPublications()
            pom {
                url.set("https://github.com/citytexi/citytexi-necto-plugin")
                licenses {
                    license {
                        name.set("MIT License")
                        url.set("https://opensource.org/licenses/MIT")
                    }
                }
                developers {
                    developer {
                        id.set("citytexi")
                        name.set("citytexi")
                    }
                }
                scm {
                    url.set("https://github.com/citytexi/citytexi-necto-plugin")
                    connection.set("scm:git:https://github.com/citytexi/citytexi-necto-plugin.git")
                    developerConnection.set("scm:git:ssh://git@github.com/citytexi/citytexi-necto-plugin.git")
                }
            }
        }

        // Fails `check` (and so CI, which never publishes) when a published module would ship without a javadoc jar or
        // with AGP's javadoc generation turned on (#31, #57). Both checks are needed: AGP's javadoc jar also shows up as a
        // `javadoc` artifact, so only the task check catches a module that falls back to it.
        // Read from the project here: inside the task's configure block below, `extensions` is the task's own.
        val publishing = extensions.getByType<PublishingExtension>()
        val projectTasks = tasks
        val projectPath = path
        val verifyJavadocPublication =
            tasks.register("verifyJavadocPublication") {
                description = "Checks that every maven publication carries a javadoc jar and that AGP javadoc generation stays off."
                group = "verification"
                val publicationsWithoutJavadoc =
                    provider {
                        publishing.publications
                            .withType<MavenPublication>()
                            .filter { publication -> publication.artifacts.none { it.classifier == "javadoc" } }
                            .map { it.name }
                    }
                // AGP 8.x names its JavaDocGenerationTask `javaDoc<Variant>Generation`.
                val agpJavadocTasks =
                    provider { projectTasks.names.filter { it.startsWith("javaDoc") && it.endsWith("Generation") } }
                doLast {
                    if (publicationsWithoutJavadoc.get().isNotEmpty()) {
                        throw GradleException(
                            "$projectPath: publications ${publicationsWithoutJavadoc.get()} have no javadoc artifact " +
                                "(Maven Central requires one)",
                        )
                    }
                    if (agpJavadocTasks.get().isNotEmpty()) {
                        throw GradleException(
                            "$projectPath: AGP javadoc generation is enabled (${agpJavadocTasks.get()}); it runs Dokka 1.4.32, " +
                                "which cannot read sealed classes on the classpath (#31, #57)",
                        )
                    }
                }
            }
        tasks.named("check") { dependsOn(verifyJavadocPublication) }
    }
}

apiValidation {
    // Test-only module, not published.
    ignoredProjects += "konsist"
    @OptIn(kotlinx.validation.ExperimentalBCVApi::class)
    klib { enabled = true }
}
