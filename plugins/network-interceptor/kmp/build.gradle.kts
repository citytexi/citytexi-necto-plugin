import groovy.json.JsonSlurper

plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.vanniktech.publish) apply false
}

// 버전의 단일 출처: 패널 manifest.json
val panelVersion: String = (JsonSlurper().parse(file("../panel/manifest.json")) as Map<*, *>)["version"] as String

allprojects {
    group = "io.github.citytexi"
    version = panelVersion
}

subprojects {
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
