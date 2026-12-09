import java.util.zip.ZipFile


plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.library)
    alias(libs.plugins.vanniktech.publish)
}

kotlin {
    explicitApi()
    androidTarget {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
            // Interface default methods compile to Java default methods, so a method added to a public interface
            // with a default body stays binary compatible for apps that implement it.
            freeCompilerArgs.add("-Xjvm-default=all")
        }
        publishLibraryVariants("release")
    }
    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            api(project(":core"))
            api(libs.ktor.client.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.ktor.client.mock)
            implementation(libs.kotlinx.coroutines.test)
        }
        androidMain.dependencies {
            // Only to inspect an OkHttp engine the app already uses; never brought in by this library.
            compileOnly(libs.ktor.client.okhttp)
            compileOnly(libs.okhttp)
        }
        val androidUnitTest by getting {
            dependencies {
                implementation(libs.ktor.client.okhttp)
                implementation(libs.ktor.client.encoding)
                implementation(libs.okhttp.mockwebserver)
            }
        }
    }
}

// -PktorTestVersion=X.Y.Z runs the Android unit tests against another Ktor version (compiled against libs.versions.ktor).
providers.gradleProperty("ktorTestVersion").orNull?.let { ktorTestVersion ->
    configurations.configureEach {
        if (name.endsWith("UnitTestRuntimeClasspath")) {
            resolutionStrategy.eachDependency {
                if (requested.group == "io.ktor") useVersion(ktorTestVersion)
            }
        }
    }
    // A newer Ktor OkHttp engine brings a newer OkHttp (5.x for Ktor 3.6), which drops classes MockWebServer 4.x
    // needs. Align the OkHttp modules so MockWebServer follows the OkHttp version the engine resolves to.
    dependencies.components.all {
        if (id.group == "com.squareup.okhttp3" && id.name in setOf("okhttp", "okhttp-jvm", "okhttp-android", "mockwebserver")) {
            belongsTo("com.squareup.okhttp3:okhttp-test-alignment:${id.version}", true)
        }
    }
    // AGP aligns the unit-test compile classpath with the runtime one, so the test sources are compiled against the
    // newer Ktor and its newer kotlinx libraries. Main code stays compiled against libs.versions.ktor.
    // Lazy: configureEach on withType realizes no task; the name check runs only for tasks the build creates anyway.
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask<*>>().configureEach {
        if (name.endsWith("UnitTestKotlinAndroid")) compilerOptions.freeCompilerArgs.add("-Xskip-metadata-version-check")
    }
}

android {
    namespace = "io.github.citytexi.necto.networkinterceptor.ktor"
    compileSdk = 35
    defaultConfig {
        minSdk = 26
        // R8 rules for the app (shipped in the AAR as proguard.txt): see the file.
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// The release AAR must carry consumer-rules.pro as its proguard.txt, or a minified app loses the rules
// (ConsumerRulesTest checks the rules themselves).
val verifyConsumerRulesInAar by tasks.registering {
    val aar = layout.buildDirectory.file("outputs/aar/ktor-release.aar")
    val rules = layout.projectDirectory.file("consumer-rules.pro")
    dependsOn("bundleReleaseAar")
    inputs.file(aar)
    inputs.file(rules)
    doLast {
        val packaged =
            ZipFile(aar.get().asFile).use { zip ->
                val entry = zip.getEntry("proguard.txt") ?: throw GradleException("ktor-release.aar has no proguard.txt")
                zip.getInputStream(entry).bufferedReader().readText()
            }
        val expected = rules.asFile.readText().trim()
        if (!packaged.contains(expected)) {
            throw GradleException("ktor-release.aar proguard.txt does not contain consumer-rules.pro:\n$packaged")
        }
    }
}
tasks.named("check") { dependsOn(verifyConsumerRulesInAar) }

mavenPublishing {
    coordinates("io.github.citytexi", "network-interceptor-ktor", version.toString())
    pom {
        name.set("network-interceptor-ktor")
        description.set("Ktor client adapter for the Necto Network Interceptor plugin.")
    }
}
