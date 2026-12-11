package io.github.citytexi.necto.networkinterceptor

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/** Counts the work dispatched to it, so a test can tell that file calls switched to this dispatcher. */
private class RecordingDispatcher(
    private val delegate: CoroutineDispatcher,
) : CoroutineDispatcher() {
    val dispatches = AtomicInteger()

    override fun dispatch(
        context: CoroutineContext,
        block: Runnable,
    ) {
        dispatches.incrementAndGet()
        delegate.dispatch(context, block)
    }
}

class FileRuleStorageTest {
    private fun dir(): File =
        kotlin.io.path
            .createTempDirectory("fileRuleStorage")
            .toFile()

    @Test fun fileIoRunsOnTheIoDispatcher() {
        // Blocking file reads and writes must not occupy the CPU-bound Default pool.
        assertSame(Dispatchers.IO, FileRuleStorage(File(dir(), "rules.json")).dispatcher)
    }

    @Test fun everyFileCallRunsOnTheGivenDispatcher() =
        runTest {
            val dispatcher = RecordingDispatcher(Dispatchers.IO)
            val storage = FileRuleStorage(File(dir(), "sub/rules.json"), dispatcher)
            storage.read()
            assertEquals(1, dispatcher.dispatches.get(), "read")
            storage.write(byteArrayOf(1))
            assertEquals(2, dispatcher.dispatches.get(), "write")
            storage.preserveCorrupt(byteArrayOf(2))
            assertEquals(3, dispatcher.dispatches.get(), "preserveCorrupt")
        }

    @Test fun missingFileReadsNull() =
        runTest {
            assertNull(FileRuleStorage(File(dir(), "sub/rules.json")).read())
        }

    @Test fun writeThenReadRoundTripsAndLeavesNoTemp() =
        runTest {
            val d = dir()
            val file = File(d, "sub/rules.json")
            val storage = FileRuleStorage(file)
            storage.write(byteArrayOf(1, 2, 3))
            storage.write(byteArrayOf(4, 5))
            assertContentEquals(byteArrayOf(4, 5), storage.read())
            assertEquals(listOf("rules.json"), file.parentFile!!.list()!!.toList())
        }

    @Test fun preserveCorruptCreatesFile() =
        runTest {
            val d = dir()
            val storage = FileRuleStorage(File(d, "rules.json"))
            storage.preserveCorrupt("bad".encodeToByteArray())
            val kept = d.listFiles()!!.single { it.name.startsWith("rules.json.corrupt-") }
            assertEquals("bad", kept.readText())
        }
}
