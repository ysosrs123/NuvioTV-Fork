package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SoftwareDecodeSpeedTest {

    @Test
    fun `the measured boxes fall on the right side`() {
        assertTrue(SoftwareDecodeSpeed.keepsUp(2_400_000L, setOf(0xd46), is64Bit = true))
        assertFalse(SoftwareDecodeSpeed.keepsUp(2_000_000L, setOf(0xd05), is64Bit = false))
    }

    @Test
    fun `a fast clock does not count for a 32-bit process`() {
        assertFalse(SoftwareDecodeSpeed.keepsUp(2_500_000L, setOf(0xd46), is64Bit = false))
        assertTrue(SoftwareDecodeSpeed.keepsUp(1_800_000L, setOf(0xd09), is64Bit = false))
    }

    @Test
    fun `a fast core or a big core is enough`() {
        assertTrue(SoftwareDecodeSpeed.keepsUp(SoftwareDecodeSpeed.FAST_CORE_KHZ, emptySet(), is64Bit = true))
        assertFalse(SoftwareDecodeSpeed.keepsUp(SoftwareDecodeSpeed.FAST_CORE_KHZ - 1, emptySet(), is64Bit = true))
        assertTrue(SoftwareDecodeSpeed.keepsUp(1_800_000L, setOf(0xd03, 0xd09), is64Bit = true))
        assertFalse(SoftwareDecodeSpeed.keepsUp(1_900_000L, setOf(0xd07), is64Bit = true))
        assertFalse(SoftwareDecodeSpeed.keepsUp(null, emptySet(), is64Bit = true))
    }

    @Test
    fun `cpu parts are read from proc cpuinfo lines`() {
        val lines = sequenceOf("processor\t: 0", "CPU part\t: 0xd05", "CPU part\t: 0xd05", "CPU part\t: 0xD0B", "Hardware\t: x")
        assertEquals(setOf(0xd05, 0xd0b), SoftwareDecodeSpeed.partsFromCpuInfo(lines))
    }
}
