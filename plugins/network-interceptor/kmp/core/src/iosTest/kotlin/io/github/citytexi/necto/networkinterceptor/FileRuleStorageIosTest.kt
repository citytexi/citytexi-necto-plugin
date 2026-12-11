@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package io.github.citytexi.necto.networkinterceptor

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.test.runTest
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSUUID
import kotlin.concurrent.AtomicInt
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Counts the work dispatched to it, so a test can tell that file calls switched to this dispatcher. */
private class RecordingDispatcher(
    private val delegate: CoroutineDispatcher,
) : CoroutineDispatcher() {
    val dispatches = AtomicInt(0)

    override fun dispatch(
        context: CoroutineContext,
        block: Runnable,
    ) {
        dispatches.incrementAndGet()
        delegate.dispatch(context, block)
    }
}

class FileRuleStorageIosTest {
    private fun dir(): String = NSTemporaryDirectory() + "fileRuleStorage-" + NSUUID().UUIDString

    @Test fun fileIoRunsOnTheIoDispatcher() {
        // Blocking file reads and writes must not occupy the CPU-bound Default pool.
        assertSame(Dispatchers.IO, FileRuleStorage(dir() + "/rules.json").dispatcher)
    }

    @Test fun everyFileCallRunsOnTheGivenDispatcher() =
        runTest {
            val dispatcher = RecordingDispatcher(Dispatchers.IO)
            val storage = FileRuleStorage(dir() + "/sub/rules.json", dispatcher)
            storage.read()
            assertEquals(1, dispatcher.dispatches.value, "read")
            storage.write(byteArrayOf(1))
            assertEquals(2, dispatcher.dispatches.value, "write")
            storage.preserveCorrupt(byteArrayOf(2))
            assertEquals(3, dispatcher.dispatches.value, "preserveCorrupt")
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
