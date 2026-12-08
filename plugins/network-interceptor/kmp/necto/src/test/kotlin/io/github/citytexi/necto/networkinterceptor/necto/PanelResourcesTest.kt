package io.github.citytexi.necto.networkinterceptor.necto

import io.github.citytexi.necto.networkinterceptor.InterceptorLogger
import io.github.citytexi.necto.networkinterceptor.NetworkInterceptorConfig
import io.github.citytexi.necto.networkinterceptor.PLUGIN_ID
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PanelResourcesTest {
    private val root = "necto-panels/$PLUGIN_ID"
    private val loader: ClassLoader = NetworkInterceptorPlugin::class.java.classLoader!!

    private fun resource(path: String): ByteArray =
        assertNotNull(loader.getResourceAsStream("$root/$path"), "missing resource $root/$path").use { it.readBytes() }

    @Test fun panelRootMatchesThePluginPanel() {
        assertEquals(root, PANEL_RESOURCE_ROOT)
    }

    @Test fun indexListsEveryPackagedFile() {
        val listed = resource("files.txt").decodeToString().lines().filter { it.isNotBlank() }
        assertTrue("manifest.json" in listed, listed.toString())
        assertTrue("index.html" in listed, listed.toString())
        assertEquals(listed.sorted(), listed)
        for (path in listed) resource(path)
    }

    @Test fun packagedManifestIsTheRepositoryManifest() {
        assertContentEquals(repoFile("networkInterceptor.manifest").readBytes(), resource("manifest.json"))
    }

    @Test fun pluginPanelReadsThePackagedFiles() =
        runTest {
            val plugin =
                NetworkInterceptorPlugin(
                    storage = MemoryRuleStorage(),
                    connection = { FakeConnection(true) },
                    config = NetworkInterceptorConfig { scope = backgroundScope },
                    reporting = null,
                    defaultLogger = InterceptorLogger.None,
                )
            assertEquals(PLUGIN_ID, plugin.id)
            val archive = assertNotNull(plugin.panel).read()
            val manifest = archive.files.single { it.path == "manifest.json" }
            assertContentEquals(repoFile("networkInterceptor.manifest").readBytes(), manifest.data)
            assertTrue(archive.files.any { it.path == "index.html" })
        }
}
