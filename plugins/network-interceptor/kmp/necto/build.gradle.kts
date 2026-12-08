plugins {
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.android.library)
    alias(libs.plugins.vanniktech.publish)
}

kotlin {
    explicitApi()
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

android {
    namespace = "io.github.citytexi.necto.networkinterceptor.necto"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core"))
    api(libs.necto.android)
    api(libs.necto.network.plugin)
    compileOnly(libs.okhttp)
    testImplementation(kotlin("test"))
}

mavenPublishing {
    coordinates("io.github.citytexi", "network-interceptor-necto", version.toString())
    pom {
        name.set("network-interceptor-necto")
        description.set("Necto Android bridge for the Network Interceptor plugin.")
    }
}
