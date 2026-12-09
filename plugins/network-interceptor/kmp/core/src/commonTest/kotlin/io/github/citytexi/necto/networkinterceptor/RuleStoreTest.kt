package io.github.citytexi.necto.networkinterceptor

import io.github.citytexi.necto.networkinterceptor.internal.RuleStore
import io.github.citytexi.necto.networkinterceptor.internal.StorageFormat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeStorage(
    var bytes: ByteArray? = null,
) : RuleStorage {
    var writes = 0
    var corrupt: ByteArray? = null
    var failRead = false
    var failPreserve = false

    override suspend fun read(): ByteArray? {
        if (failRead) throw IllegalStateException("read boom")
        return bytes
    }

    override suspend fun write(bytes: ByteArray) {
        this.bytes = bytes
        writes++
    }

    override suspend fun preserveCorrupt(bytes: ByteArray) {
        if (failPreserve) throw IllegalStateException("preserve boom")
        corrupt = bytes
    }
}

private class FixedClock(
    var now: Long = 1000,
) : Clock {
    override fun nowEpochMilliseconds(): Long = now
}

private fun rule(
    id: String,
    remaining: Long? = null,
    enabled: Boolean = true,
): JsonObject =
    buildJsonObject {
        put("id", id)
        put("enabled", enabled)
        put(
            "match",
            buildJsonObject {
                put(
                    "url",
                    buildJsonObject {
                        put("type", "glob")
                        put("value", "*")
                    },
                )
            },
        )
        put(
            "action",
            buildJsonObject {
                put("type", "breakpoint")
                put("target", "request")
            },
        )
        if (remaining != null) put("remaining", remaining)
    }

class RuleStoreTest {
    private fun TestScope.store(
        storage: FakeStorage = FakeStorage(),
        clock: Clock = FixedClock(),
    ) = RuleStore(storage, clock, InterceptorLogger.None, backgroundScope)

    private suspend fun RuleStore.ids() = snapshot().map { it.id }

    @Test fun indexMovesExistingRule() =
        runTest {
            val s = store()
            listOf("a", "b", "c").forEach { s.set(rule(it), null) }
            s.set(rule("a"), 2)
            assertEquals(listOf("b", "c", "a"), s.ids())
        }

    @Test fun indexInsertsNewRule() =
        runTest {
            val s = store()
            listOf("a", "b", "c").forEach { s.set(rule(it), null) }
            s.set(rule("d"), 1)
            assertEquals(listOf("a", "d", "b", "c"), s.ids())
        }

    @Test fun indexBeyondEndAppends() =
        runTest {
            val s = store()
            listOf("a", "b", "c").forEach { s.set(rule(it), null) }
            s.set(rule("d"), 9)
            assertEquals(listOf("a", "b", "c", "d"), s.ids())
        }

    @Test fun noIndexKeepsPositionOrAppends() =
        runTest {
            val s = store()
            listOf("a", "b", "c").forEach { s.set(rule(it), null) }
            s.set(rule("a"), null)
            s.set(rule("d"), null)
            assertEquals(listOf("a", "b", "c", "d"), s.ids())
        }

    @Test fun replaceKeepsHitCountAndClearsLastError() =
        runTest {
            val s = store()
            s.set(rule("a"), null)
            s.consume(assertNotNull(s.reserve("a")))
            s.recordError("a", "bodyNotJson", "nope")
            assertNotNull(s.snapshot().single().lastError)
            val replaced = s.set(rule("a"), null)
            assertEquals(1, replaced.hitCount)
            assertNotNull(replaced.lastHitAtMilliseconds)
            assertNull(replaced.lastError)
        }

    @Test fun reserveRespectsRemainingAndReleaseFreesIt() =
        runTest {
            val s = store()
            s.set(rule("a", remaining = 1), null)
            val first = assertNotNull(s.reserve("a"))
            assertNull(s.reserve("a"))
            s.release(first)
            val out = s.snapshot().single().toOutput()
            assertTrue(out["enabled"]!!.jsonPrimitive.boolean)
            assertEquals(1, out["remaining"]!!.jsonPrimitive.long)
            assertEquals(0, out["hitCount"]!!.jsonPrimitive.long)
            assertNotNull(s.reserve("a"))
        }

    @Test fun consumeToZeroDisablesRule() =
        runTest {
            val s = store()
            s.set(rule("a", remaining = 1), null)
            s.consume(assertNotNull(s.reserve("a")))
            val out = s.snapshot().single().toOutput()
            assertEquals(false, out["enabled"]!!.jsonPrimitive.boolean)
            assertEquals(0, out["remaining"]!!.jsonPrimitive.long)
            assertEquals(1, out["hitCount"]!!.jsonPrimitive.long)
            assertNull(s.reserve("a"))
        }

    @Test fun unlimitedAndDisabledAndMissing() =
        runTest {
            val s = store()
            s.set(rule("a"), null)
            s.set(rule("off", enabled = false), null)
            val r = assertNotNull(s.reserve("a"))
            assertNotNull(s.reserve("a"))
            s.consume(r)
            assertEquals(1, s.snapshot().first().hitCount)
            assertNull(s.reserve("off"))
            assertNull(s.reserve("missing"))
        }

    @Test fun consumeAfterReplaceOrRemoveIsNoOp() =
        runTest {
            val s = store()
            s.set(rule("a", remaining = 2), null)
            val r = assertNotNull(s.reserve("a"))
            s.set(rule("a", remaining = 2), null)
            s.consume(r)
            assertEquals(0, s.snapshot().single().hitCount)
            assertEquals(
                2,
                s
                    .snapshot()
                    .single()
                    .toOutput()["remaining"]!!
                    .jsonPrimitive.long,
            )
            val r2 = assertNotNull(s.reserve("a"))
            assertTrue(s.remove("a"))
            s.consume(r2)
            s.release(r2)
            assertTrue(s.snapshot().isEmpty())
            s.set(rule("a", remaining = 1), null)
            s.consume(r2)
            s.release(r2)
            assertEquals(0, s.snapshot().single().hitCount)
            assertNotNull(s.reserve("a"))
        }

    @Test fun reserveIsExactlyOnceUnderConcurrency() =
        runTest {
            val s = store()
            s.set(rule("a", remaining = 1), null)
            val results =
                withContextDefault {
                    (1..1000).map { async { s.reserve("a") } }.awaitAll()
                }
            assertEquals(1, results.count { it != null })
        }

    private suspend fun <T> withContextDefault(block: suspend CoroutineScope.() -> T): T =
        kotlinx.coroutines.withContext(Dispatchers.Default, block)

    @Test fun setSavesImmediatelyAndHitsDebounce() =
        runTest {
            val storage = FakeStorage()
            val s = store(storage)
            s.set(rule("a"), null)
            assertEquals(1, storage.writes)
            s.consume(assertNotNull(s.reserve("a")))
            s.recordError("a", "x", "y")
            advanceTimeBy(400)
            assertEquals(1, storage.writes)
            advanceTimeBy(200)
            assertEquals(2, storage.writes)
            val reloaded = RuleStore(storage, FixedClock(), InterceptorLogger.None, backgroundScope)
            reloaded.load()
            val r = reloaded.snapshot().single()
            assertEquals(1, r.hitCount)
            assertEquals("x", r.lastError!!["reason"]!!.jsonPrimitive.content)
        }

    @Test fun corruptFileIsPreservedAndStartsEmpty() =
        runTest {
            val storage = FakeStorage("{not json".encodeToByteArray())
            val s = store(storage)
            s.load()
            assertTrue(s.snapshot().isEmpty())
            assertEquals("{not json", storage.corrupt!!.decodeToString())
        }

    @Test fun unknownFieldsSurviveStoreRoundTrip() =
        runTest {
            val src = """{"formatVersion":1,"future":{"x":1},"rules":[{"rule":${rule("a")},"hitCount":3,"extraEntry":true}]}"""
            val storage = FakeStorage(src.encodeToByteArray())
            val s = store(storage)
            s.load()
            s.set(rule("b"), null)
            val decoded = StorageFormat.decode(storage.bytes!!)
            assertEquals(1, decoded.formatVersion)
            assertEquals(JsonPrimitive(1), decoded.extra["future"]!!.jsonObject["x"])
            assertEquals(JsonPrimitive(true), decoded.rules.first().extra["extraEntry"])
            assertEquals(3, decoded.rules.first().hitCount)
        }

    /** A file from a newer app version: its rules are used, but this version never rewrites it. */
    @Test fun newerFormatVersionIsReadButNeverOverwritten() =
        runTest {
            val src = """{"formatVersion":2,"future":{"x":1},"rules":[{"rule":${rule("a", remaining = 5)},"hitCount":3}]}"""
            val storage = FakeStorage(src.encodeToByteArray())
            val s = store(storage)
            s.load()
            assertEquals(listOf("a"), s.ids())
            assertEquals(3, s.snapshot().single().hitCount)
            s.set(rule("b"), null)
            s.consume(assertNotNull(s.reserve("a")))
            s.remove("b")
            advanceTimeBy(1000)
            assertEquals(0, storage.writes)
            assertNull(storage.corrupt)
            assertEquals(src, storage.bytes!!.decodeToString())
        }

    /** A newer file this version cannot read is not corrupt: it is neither moved aside nor overwritten. */
    @Test fun unreadableNewerFormatVersionIsKeptAsIs() =
        runTest {
            val src = """{"formatVersion":2,"rules":{"byId":{}}}"""
            val storage = FakeStorage(src.encodeToByteArray())
            val s = store(storage)
            s.load()
            assertTrue(s.snapshot().isEmpty())
            s.set(rule("a"), null)
            advanceTimeBy(1000)
            assertEquals(0, storage.writes)
            assertNull(storage.corrupt)
            assertEquals(src, storage.bytes!!.decodeToString())
        }

    @Test fun failedReadNeverOverwritesStoredFile() =
        runTest {
            val storage = FakeStorage("keep".encodeToByteArray()).also { it.failRead = true }
            val s = store(storage)
            s.load()
            s.set(rule("a"), null)
            s.consume(assertNotNull(s.reserve("a")))
            s.remove("a")
            advanceTimeBy(1000)
            assertEquals(0, storage.writes)
            assertEquals("keep", storage.bytes!!.decodeToString())
        }

    @Test fun failedPreserveNeverOverwritesCorruptFile() =
        runTest {
            val storage = FakeStorage("{not json".encodeToByteArray()).also { it.failPreserve = true }
            val s = store(storage)
            s.load()
            s.set(rule("a"), null)
            advanceTimeBy(1000)
            assertEquals(0, storage.writes)
            assertEquals(listOf("a"), s.ids())
        }

    @Test fun consumeFreesOutstandingSlot() =
        runTest {
            val s = store()
            s.set(rule("a", remaining = 3), null)
            repeat(3) { s.consume(assertNotNull(s.reserve("a"))) }
            assertNull(s.reserve("a"))
            assertEquals(3, s.snapshot().single().hitCount)
        }

    @Test fun staleReleaseDoesNotFreeNewRulesSlot() =
        runTest {
            val s = store()
            s.set(rule("a", remaining = 2), null)
            val old = assertNotNull(s.reserve("a"))
            s.set(rule("a", remaining = 1), null)
            assertNotNull(s.reserve("a"))
            s.release(old)
            assertNull(s.reserve("a"))
        }
}
