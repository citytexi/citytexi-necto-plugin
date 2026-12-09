package io.github.citytexi.necto.networkinterceptor

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** One-call-once marker tokens (spec "한 호출 한 번 표식"). */
class PassThroughTokensTest {
    @Test fun tokenIs32LowercaseHexChars() =
        runTest {
            val f = engineFixture()
            val token = f.core.issuePassThroughToken("c1")
            assertEquals(32, token.length)
            assertTrue(token.all { it in '0'..'9' || it in 'a'..'f' }, token)
        }

    @Test fun tokensDiffer() =
        runTest {
            val f = engineFixture()
            assertNotEquals(f.core.issuePassThroughToken("c1"), f.core.issuePassThroughToken("c2"))
        }

    @Test fun tokenStaysValidUntilEndCall() =
        runTest {
            val f = engineFixture()
            val token = f.core.issuePassThroughToken("c1")
            assertTrue(f.core.isPassThrough(token))
            assertTrue(f.core.isPassThrough(token))
            assertTrue(f.core.isPassThrough(token))
            f.core.endCall("c1", CallOutcome.COMPLETED)
            assertFalse(f.core.isPassThrough(token))
        }

    @Test fun endCallOfAnotherCallKeepsToken() =
        runTest {
            val f = engineFixture()
            val token = f.core.issuePassThroughToken("c1")
            f.core.endCall("c2", CallOutcome.COMPLETED)
            assertTrue(f.core.isPassThrough(token))
        }

    @Test fun unknownStringIsNotPassThrough() =
        runTest {
            val f = engineFixture()
            f.core.issuePassThroughToken("c1")
            assertFalse(f.core.isPassThrough("0123456789abcdef0123456789abcdef"))
            assertFalse(f.core.isPassThrough(""))
            assertFalse(f.core.isPassThrough("forged"))
        }
}
