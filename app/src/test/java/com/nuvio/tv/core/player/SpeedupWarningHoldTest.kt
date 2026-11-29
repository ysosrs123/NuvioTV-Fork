package com.nuvio.tv.core.player

import android.content.ComponentCallbacks2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedupWarningHoldTest {

    private val mb = 1024L * 1024L
    private var now = 1_000_000L
    private var front = true
    private var stands = true
    private var released = 0
    private var releasedAhead = 0

    private fun hold(smallBox: Boolean, fireOs: Boolean = false) =
        SpeedupWarningHold(smallBox, fireOs, { front }, { now }, { released++ }, { releasedAhead++ }, { stands })

    @Test
    fun `a small box holds the read-ahead down for ten minutes after a strong warning that stands`() {
        val h = hold(smallBox = true)
        assertEquals(181 * mb, h.room(181 * mb))
        assertTrue(h.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
        assertEquals(1, releasedAhead)
        assertTrue(h.active)
        assertEquals(SpeedupWarningHold.NO_ROOM_BYTES, h.room(181 * mb))
        assertEquals(-40 * mb, h.room(-40 * mb))
        now += SpeedupWarningHold.HOLD_MS - 1
        assertTrue(h.active)
        now += 1
        assertFalse(h.active)
        assertEquals(181 * mb, h.room(181 * mb))
    }

    @Test
    fun `a warning the box's own numbers do not back starts no hold`() {
        stands = false
        val h = hold(smallBox = true)
        assertFalse(h.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
        assertFalse(h.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertFalse(h.active)
        assertEquals(0, releasedAhead)
        assertEquals(181 * mb, h.room(181 * mb))
    }

    @Test
    fun `the warning drops the pieces past the next one and the later passes only the read ones`() {
        val h = hold(smallBox = true)
        h.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(1, releasedAhead)
        assertEquals(0, released)
        now += 9_000L
        h.room(100 * mb)
        assertEquals(0, released)
        now += 1_000L
        h.room(100 * mb)
        h.room(100 * mb)
        assertEquals(1, released)
        now += SpeedupWarningHold.HOLD_MS
        h.room(100 * mb)
        assertEquals(1, released)
        h.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(2, releasedAhead)
    }

    @Test
    fun `each further warning that stands starts the hold again, and letting the player go ends it`() {
        val h = hold(smallBox = true)
        h.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        now += 8 * 60_000L
        h.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        now += 8 * 60_000L
        assertTrue(h.active)
        h.end()
        assertFalse(h.active)
        assertEquals(181 * mb, h.room(181 * mb))
    }

    @Test
    fun `a box with more memory never holds whatever Android sends`() {
        val h = hold(smallBox = false)
        for (level in listOf(5, 10, 15, 20, 40, 60, 80)) assertFalse(h.onTrimMemory(level))
        assertFalse(h.active)
        now += SpeedupWarningHold.RELEASE_EVERY_MS
        assertEquals(700 * mb, h.room(700 * mb))
        assertEquals(-5 * mb, h.room(-5 * mb))
        assertEquals(0, released + releasedAhead)
    }

    @Test
    fun `only the warnings that cut the buffer count`() {
        val h = hold(smallBox = true)
        assertFalse(h.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertFalse(h.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW))
        assertFalse(h.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN))
        assertFalse(h.active)
        assertTrue(h.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        h.end()
        assertTrue(h.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))
    }

    @Test
    fun `Fire OS sends level 15 to everyone so there only the higher levels count`() {
        val h = hold(smallBox = true, fireOs = true)
        assertFalse(h.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL))
        assertFalse(h.active)
        assertTrue(h.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
    }

    @Test
    fun `a warning while Arc is behind another app or has no player does not hold`() {
        front = false
        val h = hold(smallBox = true)
        assertFalse(h.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE))
        assertFalse(h.active)
        assertEquals(0, releasedAhead)
    }
}
