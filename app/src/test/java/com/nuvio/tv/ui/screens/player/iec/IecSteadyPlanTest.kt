package com.nuvio.tv.ui.screens.player.iec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IecSteadyPlanTest {
    @Test
    fun `lossless sound starts steady on Amlogic only`() {
        assertEquals(IecSteadyPlan(guardJumps = true, steadyFromStart = true), iecSteadyPlan(true, false, amlogic = true, forced = false))
        assertEquals(IecSteadyPlan(guardJumps = true, steadyFromStart = true), iecSteadyPlan(false, true, amlogic = true, forced = false))
        assertEquals(IecSteadyPlan(guardJumps = true, steadyFromStart = false), iecSteadyPlan(true, false, amlogic = false, forced = false))
        assertEquals(IecSteadyPlan(guardJumps = false, steadyFromStart = false), iecSteadyPlan(false, true, amlogic = false, forced = false))
    }

    @Test
    fun `the setting lets other boxes try it, DTS-HD included`() {
        assertTrue(iecSteadyPlan(false, true, amlogic = false, forced = true).guardJumps)
        assertTrue(iecSteadyPlan(true, false, amlogic = false, forced = true).guardJumps)
    }

    @Test
    fun `off keeps the old clock`() {
        assertEquals(IecSteadyPlan(guardJumps = true, steadyFromStart = false), iecSteadyPlan(true, false, amlogic = true, forced = false, off = true))
        assertEquals(IecSteadyPlan(guardJumps = false, steadyFromStart = false), iecSteadyPlan(false, true, amlogic = true, forced = false, off = true))
    }

    @Test
    fun `a DTS core on its own is never guarded, even with the setting 1`() {
        assertFalse(iecSteadyGuard(trueHd = false, dtsHd = false, amlogic = true, forced = true, off = false))
        assertFalse(iecSteadyFromStart(trueHd = false, dtsHd = false, amlogic = true, off = false))
    }

    @Test
    fun `other formats are left alone`() {
        assertEquals(IecSteadyPlan(guardJumps = false, steadyFromStart = false), iecSteadyPlan(false, false, amlogic = true, forced = true))
    }

    @Test
    fun `amlogic boxes are found by their SoC or hardware name`() {
        assertTrue(isAmlogicBox(socManufacturer = "Amlogic", hardware = "s6"))
        assertTrue(isAmlogicBox(socManufacturer = null, hardware = "amlogic"))
        assertFalse(isAmlogicBox(socManufacturer = "", hardware = "mt8696"))
        assertFalse(isAmlogicBox(socManufacturer = null, hardware = null))
    }
}
