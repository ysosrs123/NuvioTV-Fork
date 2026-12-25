package com.nuvio.tv.core.scout

import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoutReachTest {
    private val reach = ScoutReach()

    @Test
    fun aTimeoutOrAnUnknownAddressIsUnreachable() = runTest {
        assertFalse(reach.unreachable)
        assertNull(reach.ask<String> { throw SocketTimeoutException("connect timed out") })
        assertTrue(reach.unreachable)
        assertEquals("page", reach.ask { "page" })
        assertFalse(reach.unreachable)
        reach.ask<String> { throw UnknownHostException() }
        assertTrue(reach.unreachable)
    }

    @Test
    fun anAnswerThatCannotBeReadIsNotUnreachable() = runTest {
        assertNull(reach.ask<String> { throw IllegalStateException("bad json") })
        assertFalse(reach.unreachable)
    }

    @Test
    fun aCancelledQuestionStaysCancelledAndChangesNothing() = runTest {
        val thrown = runCatching { reach.ask<String> { throw CancellationException("left") } }.exceptionOrNull()
        assertTrue(thrown is CancellationException)
        assertFalse(reach.unreachable)
    }
}
