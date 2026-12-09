@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.citytexi.necto.networkinterceptor

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FileRuleStorageIosTest {
    private fun dir(): String = NSTemporaryDirectory() + "fileRuleStorage-" + NSUUID().UUIDString

    @Test fun fileIoRunsOnTheIoDispatcher() {
        // Blocking file reads and writes must not occupy the CPU-bound Default pool.
        assertSame(Dispatchers.IO, FileRuleStorage(dir() + "/rules.json").dispatcher)
    }

    @Test fun missingFileReadsNull() =
        runTest {
            assertNull(FileRuleStorage(dir() + "/sub/rules.json").read())
        }

    @Test fun writeThenReadRoundTrips() =
        runTest {
            val storage = FileRuleStorage(dir() + "/sub/rules.json")
            storage.write(byteArrayOf(1, 2, 3))
            storage.write(byteArrayOf(4, 5))
            assertContentEquals(byteArrayOf(4, 5), storage.read())
        }

    @Test fun preserveCorruptCreatesFile() =
        runTest {
            val d = dir()
            FileRuleStorage("$d/rules.json").preserveCorrupt("bad".encodeToByteArray())
            val names = NSFileManager.defaultManager.contentsOfDirectoryAtPath(d, error = null).orEmpty()
            assertTrue(names.any { (it as String).startsWith("rules.json.corrupt-") })
        }
}
