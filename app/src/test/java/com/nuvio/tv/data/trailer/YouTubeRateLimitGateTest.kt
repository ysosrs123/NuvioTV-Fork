package com.nuvio.tv.data.trailer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeRateLimitGateTest {

    private var now = 1_000_000L
    private val gate = YouTubeRateLimitGate { now }

    @Test
    fun `is open until youtube refuses a request`() {
        assertFalse(gate.isBlocked())
    }

    @Test
    fun `stays blocked for the whole pause, then opens`() {
        val cooldown = gate.onRateLimited()

        assertEquals(YouTubeRateLimitGate.BASE_COOLDOWN_MS, cooldown)
        now += cooldown - 1
        assertTrue(gate.isBlocked())
        now += 1
        assertFalse(gate.isBlocked())
    }

    @Test
    fun `each strike doubles the pause up to the cap`() {
        val pauses = List(7) { gate.onRateLimited() }

        assertEquals(
            listOf(1L, 2L, 4L, 5L, 5L, 5L, 5L).map { it * 60_000L },
            pauses
        )
    }

    @Test
    fun `a bot check is one fixed ten minute pause that does not double`() {
        val pauses = List(3) { gate.onBotCheck(); gate.remainingMs() }

        assertEquals(List(3) { 10 * 60_000L }, pauses)
        assertTrue(gate.isBotCheck())
        now += 10 * 60_000L
        assertFalse(gate.isBlocked())
        assertFalse(gate.isBotCheck())
    }

    @Test
    fun `an ordinary rate limit is not a bot check and a bot check does not feed the doubling`() {
        gate.onBotCheck()
        assertEquals(YouTubeRateLimitGate.BASE_COOLDOWN_MS, gate.onRateLimited())
        assertFalse(gate.isBotCheck())
    }

    @Test
    fun `the same visitor id refused again after the pause is reported to one lookup only`() {
        assertFalse(gate.onBotCheck("a"))
        assertFalse(gate.onBotCheck("a"))
        now += YouTubeRateLimitGate.BOT_CHECK_COOLDOWN_MS
        assertTrue(gate.onBotCheck("a"))
        assertFalse(gate.onBotCheck("a"))
    }

    @Test
    fun `another visitor id or a success in between is a first refusal`() {
        gate.onBotCheck("a")
        now += YouTubeRateLimitGate.BOT_CHECK_COOLDOWN_MS
        assertFalse(gate.onBotCheck("b"))
        gate.onSuccess()
        assertFalse(gate.onBotCheck("b"))
    }

    @Test
    fun `a success clears a bot check`() {
        gate.onBotCheck()
        gate.onSuccess()

        assertFalse(gate.isBlocked())
        assertFalse(gate.isBotCheck())
    }

    @Test
    fun `a success resets the pause`() {
        repeat(3) { gate.onRateLimited() }
        gate.onSuccess()

        assertFalse(gate.isBlocked())
        assertEquals(YouTubeRateLimitGate.BASE_COOLDOWN_MS, gate.onRateLimited())
    }
}
