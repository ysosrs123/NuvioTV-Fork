package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SoftwareDecodeSpeedTest {

    @Test
    fun `the measured boxes fall on the right side`() {
        assertTrue(SoftwareDecodeSpeed.keepsUp(2_400_000L, setOf(0xd46)))
        assertFalse(SoftwareDecodeSpeed.keepsUp(2_000_000L, setOf(0xd05)))
    }

    @Test
    fun `a fast core or a big core is enough`() {
        assertTrue(SoftwareDecodeSpeed.keepsUp(SoftwareDecodeSpeed.FAST_CORE_KHZ, emptySet()))
        assertFalse(SoftwareDecodeSpeed.keepsUp(SoftwareDecodeSpeed.FAST_CORE_KHZ - 1, emptySet()))
        assertTrue(SoftwareDecodeSpeed.keepsUp(1_800_000L, setOf(0xd03, 0xd09)))
        assertFalse(SoftwareDecodeSpeed.keepsUp(1_900_000L, setOf(0xd07)))
        assertFalse(SoftwareDecodeSpeed.keepsUp(null, emptySet()))
    }

    @Test
    fun `cpu parts are read from proc cpuinfo lines`() {
        val lines = sequenceOf("processor\t: 0", "CPU part\t: 0xd05", "CPU part\t: 0xd05", "CPU part\t: 0xD0B", "Hardware\t: x")
        assertEquals(setOf(0xd05, 0xd0b), SoftwareDecodeSpeed.partsFromCpuInfo(lines))
    }
}
