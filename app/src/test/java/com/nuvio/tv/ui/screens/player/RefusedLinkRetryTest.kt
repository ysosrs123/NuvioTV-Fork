package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RefusedLinkRetryTest {
    private val played = RefusalEvidence(answeredBefore = true)

    private fun applies(
        code: Int = 400, evidence: RefusalEvidence = played, picture: Boolean = true, wholeFile: Boolean = true, own: Boolean = false
    ) = RefusedLinkRetry.applies(code, evidence, picture, wholeFile, own)

    @Test
    fun `a film's link refused while it plays is asked again`() {
        listOf(400, 401, 403, 410).forEach { assertTrue("$it", applies(code = it)) }
        listOf(404, 416, 429, 500, 503).forEach { assertFalse("$it", applies(code = it)) }
    }

    @Test
    fun `a start, a stream in pieces, a live stream and the box's own engine keep their way`() {
        assertFalse(applies(picture = false))
        assertFalse(applies(evidence = RefusalEvidence.NONE))
        assertFalse(applies(wholeFile = false))
        assertFalse(applies(own = true))
    }

    @Test
    fun `the waits grow and several tries fit in forty seconds`() {
        val retry = RefusedLinkRetry()
        var now = 1_000L
        val waits = (1..5).map { count -> retry.nextWaitMs(count, now)!!.also { now += it + 1_000L } }
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 15_000L, 30_000L), waits)
        assertEquals(30_000L, retry.nextWaitMs(6, now))
        assertTrue(waits.take(4).sum() + 4_000L < 42_000L)
    }

    @Test
    fun `it gives up after three minutes of refusals and starts afresh later`() {
        val retry = RefusedLinkRetry()
        var now = 1_000L
        var count = 1
        while (now < 1_000L + RefusedLinkRetry.GIVE_UP_MS) {
            now += retry.nextWaitMs(count++, now)!! + 1_000L
        }
        assertNull(retry.nextWaitMs(count, now))
        assertFalse(retry.waiting(now))
        assertEquals(2_000L, retry.nextWaitMs(1, now + 600_000L))
    }

    @Test
    fun `the player is told soon once nothing is loaded, and only then`() {
        val retry = RefusedLinkRetry()
        assertFalse(retry.waiting(1_000L))
        retry.nextWaitMs(1, 1_000L)
        assertTrue(retry.waiting(3_500L))
        assertFalse(retry.waiting(60_000L))
    }
}
