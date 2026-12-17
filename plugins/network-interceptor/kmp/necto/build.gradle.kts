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

val panelDirectory: File = rootProject.file("../panel")
val contractFile: File = rootProject.file("../contract.md")

android {
    namespace = "io.github.citytexi.necto.networkinterceptor.necto"
    compileSdk = 35
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.all { test ->
            test.systemProperty("networkInterceptor.contract", contractFile.absolutePath)
            test.systemProperty("networkInterceptor.manifest", File(panelDirectory, "manifest.json").absolutePath)
        }
    }
}

/**
 * Packages the panel as Java resources under `necto-panels/<plugin id>/` with the `files.txt` index that
 * `NectoPluginPanel.resources` reads. Uses the panel build output (`panel/dist`) when it exists, otherwise
 * `panel/manifest.json` plus a placeholder `index.html`. The packaged manifest is always the repository's
 * `panel/manifest.json`; a `dist` manifest that differs from it fails the build.
 */
abstract class PackageNectoPanel : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifest: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val placeholderIndex: RegularFileProperty

    @get:Internal
    abstract val distDirectory: DirectoryProperty

    /** The `dist` files, tracked so a rebuilt panel repackages. Empty while `dist` does not exist. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val distFiles: ConfigurableFileCollection

    @get:Input
    abstract val pluginId: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun packagePanel() {
        val out = outputDirectory.get().asFile
        out.deleteRecursively()
        val root = File(out, "necto-panels/${pluginId.get()}")
        root.mkdirs()
        val manifestFile = manifest.get().asFile
        val dist = distDirectory.get().asFile
        if (dist.isDirectory) {
            val distManifest = File(dist, "manifest.json")
            if (distManifest.isFile && !distManifest.readBytes().contentEquals(manifestFile.readBytes())) {
                throw GradleException("$distManifest differs from $manifestFile; rebuild the panel")
            }
            dist.copyRecursively(root, overwrite = true)
        } else {
            placeholderIndex.get().asFile.copyTo(File(root, "index.html"), overwrite = true)
        }
        manifestFile.copyTo(File(root, "manifest.json"), overwrite = true)
        val paths =
            root
                .walkTopDown()
                .filter { it.isFile }
                .map { it.relativeTo(root).invariantSeparatorsPath }
                .filter { it != "files.txt" }
                .sorted()
                .toList()
        File(root, "files.txt").writeText(paths.joinToString(separator = "\n", postfix = "\n"))
    }
}

val packageNectoPanel =
    tasks.register<PackageNectoPanel>("packageNectoPanel") {
        manifest.set(File(panelDirectory, "manifest.json"))
        placeholderIndex.set(layout.projectDirectory.file("src/main/panel-placeholder/index.html"))
        distDirectory.set(File(panelDirectory, "dist"))
        distFiles.from(fileTree(File(panelDirectory, "dist")))
        // The resource root is named after the plugin id, read from the same manifest the panel ships.
        pluginId.set(provider { (groovy.json.JsonSlurper().parse(File(panelDirectory, "manifest.json")) as Map<*, *>)["id"] as String })
        outputDirectory.set(layout.buildDirectory.dir("generated/necto-panel"))
    }

androidComponents {
    onVariants { variant ->
        variant.sources.resources?.addGeneratedSourceDirectory(packageNectoPanel, PackageNectoPanel::outputDirectory)
    }
}

dependencies {
    api(project(":core"))
    api(libs.necto.android)
    api(libs.necto.network.plugin)
    compileOnly(libs.okhttp)
    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.test)
}

mavenPublishing {
    coordinates("io.github.citytexi", "network-interceptor-necto", version.toString())
    pom {
        name.set("network-interceptor-necto")
        description.set("Necto Android bridge for the Network Interceptor plugin.")
    }
}
