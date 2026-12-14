package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PositionStallRecoveryTest {

    private fun PositionStallRecovery.ask(
        nowMs: Long,
        key: String = "a",
        seekable: Boolean = true,
        userSeeking: Boolean = false
    ) = shouldReseek(nowMs, key, seekable, userSeeking)

    @Test
    fun `a freeze gets one re-seek`() {
        val recovery = PositionStallRecovery()
        assertTrue(recovery.ask(10_000L))
        assertEquals(1, recovery.reseekCount)
    }

    @Test
    fun `a second freeze within ten seconds is left alone, the next twelve second offer is taken`() {
        val recovery = PositionStallRecovery()
        assertTrue(recovery.ask(10_000L))
        assertFalse(recovery.ask(15_000L))
        assertTrue(recovery.ask(22_000L))
    }

    @Test
    fun `no more than three per stream`() {
        val recovery = PositionStallRecovery()
        assertTrue(recovery.ask(0L))
        assertTrue(recovery.ask(100_000L))
        assertTrue(recovery.ask(200_000L))
        assertFalse(recovery.ask(300_000L))
        assertFalse(recovery.ask(900_000L))
        assertEquals(3, recovery.reseekCount)
    }

    @Test
    fun `a new stream starts the count again`() {
        val recovery = PositionStallRecovery()
        repeat(3) { assertTrue(recovery.ask(it * 100_000L)) }
        assertFalse(recovery.ask(300_000L))
        assertTrue(recovery.ask(300_001L, key = "b"))
        assertEquals(1, recovery.reseekCount)
    }

    @Test
    fun `never while the viewer is seeking`() {
        val recovery = PositionStallRecovery()
        assertFalse(recovery.ask(10_000L, userSeeking = true))
        assertEquals(0, recovery.reseekCount)
        assertTrue(recovery.ask(11_000L))
    }

    @Test
    fun `never on a stream that cannot seek`() {
        val recovery = PositionStallRecovery()
        assertFalse(recovery.ask(10_000L, seekable = false))
        assertEquals(0, recovery.reseekCount)
    }
}
