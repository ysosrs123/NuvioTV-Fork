package com.nuvio.tv.ui.screens.player.iec

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class IecTooSlowRouteTest {

    @Before
    fun setUp() {
        PlatformIecAudioTrackFactory.clearForTest()
    }

    @After
    fun tearDown() {
        PlatformIecAudioTrackFactory.clearForTest()
    }

    @Test
    fun `the too-slow mark survives a new probe on the same output`() {
        val factory = PlatformIecAudioTrackFactory()
        factory.markIecTooSlow()
        PlatformIecAudioTrackFactory.invalidateIec61937ProbeMemo()
        PlatformIecAudioTrackFactory.probeFoundIecUsableForTest()

        assertFalse(factory.iec61937Ready())
        assertFalse(factory.iec61937ReadyAt(192_000))
        assertFalse(factory.iec61937ReadyAt(176_400))
        assertTrue(PlatformIecAudioTrackFactory.iecSettledAt(192_000))
    }

    @Test
    fun `an output change clears the too-slow mark`() {
        val factory = PlatformIecAudioTrackFactory()
        factory.markIecTooSlow()
        PlatformIecAudioTrackFactory.invalidateIec61937ProbeMemo(routeChanged = true)
        PlatformIecAudioTrackFactory.probeFoundIecUsableForTest()

        assertTrue(factory.iec61937Ready())
        assertTrue(factory.iec61937ReadyAt(192_000))
    }

    @Test
    fun `a slow E-AC-3 output keeps its mark until the output changes, and IEC stays usable`() {
        val factory = PlatformIecAudioTrackFactory()
        assertFalse(factory.eac3TooSlowOnRoute())
        factory.markEac3TooSlow()
        PlatformIecAudioTrackFactory.invalidateIec61937ProbeMemo()
        PlatformIecAudioTrackFactory.probeFoundIecUsableForTest()
        assertTrue(PlatformIecAudioTrackFactory().eac3TooSlowOnRoute())
        assertTrue(factory.iec61937Ready())
        assertFalse(factory.iecPlainWriterOnRoute())

        PlatformIecAudioTrackFactory.invalidateIec61937ProbeMemo(routeChanged = true)
        assertFalse(factory.eac3TooSlowOnRoute())
    }

    @Test
    fun `an output saved as needing the plain writer for TrueHD is not taken as slow for E-AC-3`() {
        PlatformIecAudioTrackFactory.restoreIecPlainWriter()
        assertFalse(PlatformIecAudioTrackFactory().eac3TooSlowOnRoute())
    }

    @Test
    fun `the plain writer mark survives a new probe and leaves IEC usable`() {
        val factory = PlatformIecAudioTrackFactory()
        factory.markIecPlainWriter()
        PlatformIecAudioTrackFactory.invalidateIec61937ProbeMemo()
        PlatformIecAudioTrackFactory.probeFoundIecUsableForTest()

        assertTrue(factory.iecPlainWriterOnRoute())
        assertTrue(PlatformIecAudioTrackFactory().iecPlainWriterOnRoute())
        assertTrue(factory.iec61937Ready())
    }

    @Test
    fun `a plain writer saved for the output in an earlier run is restored`() {
        PlatformIecAudioTrackFactory.restoreIecPlainWriter()

        assertTrue(PlatformIecAudioTrackFactory().iecPlainWriterOnRoute())
        PlatformIecAudioTrackFactory.invalidateIec61937ProbeMemo(routeChanged = true)
        assertFalse(PlatformIecAudioTrackFactory().iecPlainWriterOnRoute())
    }

    @Test
    fun `forgetting the plain writer turns it off for this run`() {
        PlatformIecAudioTrackFactory.restoreIecPlainWriter()
        PlatformIecAudioTrackFactory.forgetIecPlainWriter()

        assertFalse(PlatformIecAudioTrackFactory().iecPlainWriterOnRoute())
    }

    @Test
    fun `the first plain writer trip is handed to the player to save`() {
        val owner = Any()
        var saved = 0
        PlatformIecAudioTrackFactory.setPlainWriterMarkedListener(owner) { saved++ }
        PlatformIecAudioTrackFactory().markIecPlainWriter()
        assertEquals(1, saved)

        PlatformIecAudioTrackFactory.clearPlainWriterMarkedListener(Any())
        PlatformIecAudioTrackFactory().markIecPlainWriter()
        assertEquals(2, saved)

        PlatformIecAudioTrackFactory.clearPlainWriterMarkedListener(owner)
        PlatformIecAudioTrackFactory().markIecPlainWriter()
        assertEquals(2, saved)
    }

    @Test
    fun `an output change clears the plain writer mark`() {
        val factory = PlatformIecAudioTrackFactory()
        factory.markIecPlainWriter()
        PlatformIecAudioTrackFactory.invalidateIec61937ProbeMemo(routeChanged = true)

        assertFalse(factory.iecPlainWriterOnRoute())
    }
}
