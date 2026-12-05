package com.nuvio.tv.ui.screens.player.iec

import org.junit.After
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
    fun `an output change clears the plain writer mark`() {
        val factory = PlatformIecAudioTrackFactory()
        factory.markIecPlainWriter()
        PlatformIecAudioTrackFactory.invalidateIec61937ProbeMemo(routeChanged = true)

        assertFalse(factory.iecPlainWriterOnRoute())
    }
}
