pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
        google()
        maven("https://jitpack.io") {
            content { includeGroup("com.github.toss.necto") }
        }
    }
}

rootProject.name = "network-interceptor"

include(":core", ":ktor", ":necto", ":okhttp", ":konsist")
