plugins {
    // BCV reads `kotlin.target` the moment `kotlin-android` is applied. In KGP 2.x that value is only ready once an
    // Android plugin has been applied, so the Android plugin must come first.
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.vanniktech.publish)
}

kotlin {
    explicitApi()
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        // Interface default methods compile to Java default methods (binary-compatible additions).
        freeCompilerArgs.add("-Xjvm-default=all")
    }
}

android {
    namespace = "io.github.citytexi.necto.networkinterceptor.okhttp"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":core"))
    // The adapter is an okhttp3.Interceptor, so OkHttp is part of its public API. 4.12.0 is the minimum supported.
    api(libs.okhttp)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}

mavenPublishing {
    coordinates("io.github.citytexi", "network-interceptor-okhttp", version.toString())
    pom {
        name.set("network-interceptor-okhttp")
        description.set("OkHttp adapter for the Necto Network Interceptor plugin.")
    }
}
