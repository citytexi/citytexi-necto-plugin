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

subprojects {
    // Every module, present and future, is checked by ktlint; rules live in the repository root .editorconfig.
    apply(plugin = ktlintPluginId)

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
    }
}

apiValidation {
    // Test-only module, not published.
    ignoredProjects += "konsist"
    @OptIn(kotlinx.validation.ExperimentalBCVApi::class)
    klib { enabled = true }
}
