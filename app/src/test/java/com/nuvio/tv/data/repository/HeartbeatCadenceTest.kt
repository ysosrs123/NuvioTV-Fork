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
