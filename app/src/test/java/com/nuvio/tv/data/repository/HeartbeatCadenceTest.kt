package com.nuvio.tv.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeartbeatCadenceTest {
    private val start = 1_000_000L

    @Test
    fun `the first reading is always due`() {
        assertTrue(HeartbeatCadence.due(null, 0, 500, start, force = false, moveMb = 32))
    }

    @Test
    fun `a quiet minute reuses the last reading`() {
        assertFalse(HeartbeatCadence.due(start, 500, 510, start + 60_000, force = false, moveMb = 32))
        assertFalse(HeartbeatCadence.due(start, 500, 480, start + 120_000, force = false, moveMb = 32))
    }

    @Test
    fun `the reading is repeated after three minutes`() {
        assertTrue(HeartbeatCadence.due(start, 500, 500, start + HeartbeatCadence.MAX_AGE_MS, force = false, moveMb = 32))
    }

    @Test
    fun `a big move in either direction or a memory warning repeats it at once`() {
        assertTrue(HeartbeatCadence.due(start, 500, 532, start + 60_000, force = false, moveMb = 32))
        assertTrue(HeartbeatCadence.due(start, 500, 468, start + 60_000, force = false, moveMb = 32))
        assertTrue(HeartbeatCadence.due(start, 500, 500, start + 1_000, force = true, moveMb = 32))
    }

    private fun duePlaying(ageMs: Long, mark: Long = 500, force: Boolean = false, warned: Boolean = false) =
        HeartbeatCadence.dueWhilePlaying(start, 500, mark, start + ageMs, force, moveMb = 48, warned = warned)

    @Test
    fun `a quiet film gets a reading every ten minutes`() {
        assertFalse(duePlaying(HeartbeatCadence.MAX_AGE_MS))
        assertFalse(duePlaying(HeartbeatCadence.MAX_AGE_PLAYING_MS - 1))
        assertTrue(duePlaying(HeartbeatCadence.MAX_AGE_PLAYING_MS))
        assertTrue(HeartbeatCadence.dueWhilePlaying(null, 0, 500, start, force = false, moveMb = 48, warned = false))
    }

    @Test
    fun `during a film a big move or a warning brings the next reading forward, a strong warning at once`() {
        assertFalse(duePlaying(HeartbeatCadence.MAX_AGE_MS - 1, mark = 600))
        assertTrue(duePlaying(HeartbeatCadence.MAX_AGE_MS, mark = 548))
        assertTrue(duePlaying(HeartbeatCadence.MAX_AGE_MS, mark = 452))
        assertFalse(duePlaying(HeartbeatCadence.MAX_AGE_MS - 1, warned = true))
        assertTrue(duePlaying(HeartbeatCadence.MAX_AGE_MS, warned = true))
        assertTrue(duePlaying(1_000, force = true))
    }

    @Test
    fun `during a film the open files are walked once and written again with their age`() {
        val walks = mutableListOf<Boolean>()
        val files = OpenFilesReading { playing -> walks += playing; listOf("Picture buffers: ${walks.size}") }
        fun at(minute: Int, playing: Boolean, force: Boolean = false, warnedAt: Int = 0) =
            files.lines(playing, start + minute * 60_000L, 500, force, 48, start + warnedAt * 60_000L).single()

        assertEquals("Picture buffers: 1", at(0, playing = false))
        assertEquals("Picture buffers: 2", at(1, playing = false))
        assertEquals("Picture buffers: 3", at(2, playing = true))
        assertEquals("Picture buffers: 3", at(3, playing = true))
        assertEquals("Picture buffers: 3 (read 540 s ago)", at(11, playing = true))
        assertEquals("Picture buffers: 4", at(12, playing = true))
        assertEquals("Picture buffers: 5", at(13, playing = true, force = true))
        assertEquals("Picture buffers: 5 (read 120 s ago)", at(15, playing = true, warnedAt = 14))
        assertEquals("Picture buffers: 6", at(16, playing = true, warnedAt = 14))
        assertEquals("Picture buffers: 7", at(17, playing = false))
        assertEquals(listOf(false, false, true, true, true, true, false), walks)
    }

    @Test
    fun `an old reading shows its age and a recent one does not`() {
        assertEquals("Address maps: 9", HeartbeatCadence.withAge("Address maps: 9", 60_000))
        assertEquals("Address maps: 9 (read 120 s ago)", HeartbeatCadence.withAge("Address maps: 9", 120_000))
    }

    @Test
    fun `lines from a reading carry the age of the map file read`() {
        val facts = AddressMaps.Facts(maps = 3_000, largestGapMb = 180)
        val reading = AddressSpaceSample.Reading(
            usedMb = 2_000, readAtMs = start + 120_000, facts = facts, kinds = "Address space by kind: malloc 640 MB",
            mapsAtMs = start, mapsUsedMb = 1_990
        )
        assertEquals(
            "Address maps: 3000, largest gap 180 MB (read 120 s ago)",
            AddressSpaceSample.mapsLine(reading, start + 120_000)
        )
        assertEquals(
            "Address space by kind: malloc 640 MB (read 120 s ago)",
            AddressSpaceSample.kindsLine(reading, start + 120_000)
        )
        assertEquals("Address maps: 3000, largest gap 180 MB", AddressSpaceSample.mapsLine(reading, start + 10_000))
        assertNull(AddressSpaceSample.mapsLine(null, start))
        assertNull(AddressSpaceSample.kindsLine(null, start))
    }
}
