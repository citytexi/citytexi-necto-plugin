package io.github.citytexi.necto.networkinterceptor.ktor

import io.ktor.client.engine.okhttp.OkHttpConfig
import java.io.File
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * `consumer-rules.pro` (shipped in the AAR as `proguard.txt`) must stay in step with the code: an app that minifies
 * must keep the OkHttp engine members [engineHasInnerAdapter] reads by reflection, and must not fail R8 for the
 * OkHttp types this library names when the app has no OkHttp engine. The AAR packaging itself is checked by the
 * Gradle task `verifyConsumerRulesInAar` (part of `check`).
 */
class ConsumerRulesTest {
    /** Unit tests run in the module directory. */
    private val rules = File("consumer-rules.pro").readText()
    private val ruleLines =
        rules
            .lineSequence()
            .map { it.substringBefore('#').trim() }
            .filter { it.isNotEmpty() }
            .toList()

    @Test fun keepsTheOkHttpConfigMembersReadByReflection() {
        val block =
            Regex("""-keepclassmembers class io\.ktor\.client\.engine\.okhttp\.OkHttpConfig \{([^}]*)\}""")
                .find(rules)
                ?.groupValues
                ?.get(1)
        checkNotNull(block) { "no -keepclassmembers block for OkHttpConfig in:\n$rules" }
        assertTrue(block.contains("getConfig$*();"), block)
        assertTrue(Regex("""\*\*\* config;""").containsMatchIn(block), block)
        // The rule names members the Ktor version in use really has: the getter, or else the field.
        val type = OkHttpConfig::class.java
        val hasGetter = type.methods.any { it.name.startsWith("getConfig$") && it.parameterCount == 0 }
        val hasField = runCatching { type.getDeclaredField("config") }.isSuccess
        assertTrue(hasGetter || hasField, "OkHttpConfig has neither getConfig$* nor config")
    }

    @Test fun everyOkHttpTypeTheCodeNamesIsCoveredByDontwarn() {
        val dontwarn = ruleLines.filter { it.startsWith("-dontwarn ") }.map { it.removePrefix("-dontwarn ").trim() }.toSet()
        val named = referencedOkHttpTypes()
        assertTrue(named.isNotEmpty(), "found no OkHttp types in the compiled classes; the scan is broken")
        val missing = named - dontwarn
        assertTrue(missing.isEmpty(), "missing -dontwarn for $missing (rules: $dontwarn)")
    }

    /** OkHttp and Ktor OkHttp engine types named in this module's compiled main classes, as Java class names. */
    private fun referencedOkHttpTypes(): Set<String> {
        val location =
            File(
                Class
                    .forName("io.github.citytexi.necto.networkinterceptor.ktor.EngineInspection_androidKt")
                    .protectionDomain.codeSource.location
                    .toURI(),
            )
        val pattern = Regex("""(?:okhttp3|io/ktor/client/engine/okhttp)/[A-Za-z0-9_$/]+""")
        // AGP puts the main classes on the unit test classpath as a directory or as a jar.
        val classFiles: List<ByteArray> =
            if (location.isDirectory) {
                location
                    .walk()
                    .filter { it.isFile && it.name.endsWith(".class") }
                    .map { it.readBytes() }
                    .toList()
            } else {
                ZipFile(location).use { zip ->
                    zip
                        .entries()
                        .asSequence()
                        .filter { it.name.endsWith(".class") }
                        .map { entry -> zip.getInputStream(entry).use { it.readBytes() } }
                        .toList()
                }
            }
        return classFiles
            .flatMap { bytes -> pattern.findAll(String(bytes, Charsets.ISO_8859_1)).map { it.value }.toList() }
            .map { it.replace('/', '.') }
            .toSet()
    }
}
