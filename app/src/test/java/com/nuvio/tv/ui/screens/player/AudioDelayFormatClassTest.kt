package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.local.AudioDelayRouteDataStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioDelayFormatClassTest {
    private val route = "type:hdmi|name:denon_avr"
    private val player = Any()

    @Test
    fun `class keys add the class to the route key`() {
        assertEquals("$route|pcm", audioDelayClassKey(route, AudioDelayFormatClass.PCM))
        assertEquals("$route|bitstream", audioDelayClassKey(route, AudioDelayFormatClass.BITSTREAM))
    }

    @Test
    fun `a value saved for the class wins over the route value`() {
        assertEquals(80, resolveStoredAudioDelayMs(classMs = 80, routeMs = 120))
    }

    @Test
    fun `without a class value the route value applies`() {
        assertEquals(120, resolveStoredAudioDelayMs(classMs = null, routeMs = 120))
    }

    @Test
    fun `a class value of 0 wins over a route value`() {
        assertEquals(0, resolveStoredAudioDelayMs(classMs = 0, routeMs = 120))
    }

    @Test
    fun `nothing saved gives no delay`() {
        assertEquals(0, resolveStoredAudioDelayMs(classMs = null, routeMs = null))
    }

    @Test
    fun `each class names the other`() {
        assertEquals(AudioDelayFormatClass.BITSTREAM, AudioDelayFormatClass.PCM.other)
        assertEquals(AudioDelayFormatClass.PCM, AudioDelayFormatClass.BITSTREAM.other)
    }

    @Test
    fun `the other class keeps the route value from before a change`() {
        assertEquals(120, AudioDelayRouteDataStore.otherClassPinMs(otherClassMs = null, routeMs = 120))
        assertEquals(0, AudioDelayRouteDataStore.otherClassPinMs(otherClassMs = null, routeMs = null))
    }

    @Test
    fun `a value the other class already has is left alone`() {
        assertNull(AudioDelayRouteDataStore.otherClassPinMs(otherClassMs = 40, routeMs = 120))
        assertNull(AudioDelayRouteDataStore.otherClassPinMs(otherClassMs = 0, routeMs = 120))
    }

    @Test
    fun `bluetooth is pcm without a reading`() {
        assertEquals(AudioDelayFormatClass.PCM, knownAudioDelayFormatClass(route, isBluetooth = true, reading = null))
        assertEquals(
            AudioDelayFormatClass.PCM,
            resolveAudioDelayFormatClass(
                isBluetooth = true,
                outputConfigured = false,
                iecActive = false,
                iecOpenPending = false,
                directPassthrough = false
            )
        )
    }

    @Test
    fun `a reading counts only on the route it was taken on`() {
        val reading = AudioDelayClassReading(route, AudioDelayFormatClass.BITSTREAM)
        assertEquals(AudioDelayFormatClass.BITSTREAM, knownAudioDelayFormatClass(route, false, reading))
        assertNull(knownAudioDelayFormatClass("type:hdmi|name:lg_tv", false, reading))
        assertNull(knownAudioDelayFormatClass(route, false, null))
    }

    @Test
    fun `output class follows the open output`() {
        assertNull(resolve(outputConfigured = false))
        assertEquals(AudioDelayFormatClass.PCM, resolve(outputConfigured = true))
        assertEquals(AudioDelayFormatClass.BITSTREAM, resolve(outputConfigured = true, directPassthrough = true))
        assertEquals(AudioDelayFormatClass.BITSTREAM, resolve(outputConfigured = true, iecActive = true))
    }

    @Test
    fun `output class waits while the IEC output is about to open`() {
        assertNull(resolve(outputConfigured = true, iecOpenPending = true))
        assertEquals(
            AudioDelayFormatClass.BITSTREAM,
            resolve(outputConfigured = true, iecOpenPending = true, iecActive = true)
        )
    }

    @Test
    fun `unknown to known re-applies`() {
        assertTrue(shouldReapplyAudioDelayClass(null, AudioDelayFormatClass.PCM))
        assertTrue(shouldReapplyAudioDelayClass(null, AudioDelayFormatClass.BITSTREAM))
    }

    @Test
    fun `same class does not re-apply`() {
        assertFalse(shouldReapplyAudioDelayClass(AudioDelayFormatClass.PCM, AudioDelayFormatClass.PCM))
        assertFalse(shouldReapplyAudioDelayClass(AudioDelayFormatClass.BITSTREAM, AudioDelayFormatClass.BITSTREAM))
    }

    @Test
    fun `class change re-applies`() {
        assertTrue(shouldReapplyAudioDelayClass(AudioDelayFormatClass.BITSTREAM, AudioDelayFormatClass.PCM))
        assertTrue(shouldReapplyAudioDelayClass(AudioDelayFormatClass.PCM, AudioDelayFormatClass.BITSTREAM))
    }

    @Test
    fun `no reading changes nothing`() {
        assertFalse(shouldReapplyAudioDelayClass(AudioDelayFormatClass.PCM, null))
        assertFalse(shouldReapplyAudioDelayClass(null, null))
    }

    @Test
    fun `a load for the same player stream and route is used`() {
        assertTrue(audioDelayClassReadStillCurrent(player, player, "a", "a", route, route))
    }

    @Test
    fun `a stale load is dropped`() {
        assertFalse(audioDelayClassReadStillCurrent(player, Any(), "a", "a", route, route))
        assertFalse(audioDelayClassReadStillCurrent(player, null, "a", "a", route, route))
        assertFalse(audioDelayClassReadStillCurrent(player, player, "a", "b", route, route))
        assertFalse(audioDelayClassReadStillCurrent(player, player, "a", "a", route, "type:hdmi|name:lg_tv"))
        assertFalse(audioDelayClassReadStillCurrent(player, player, "a", "a", route, null))
    }

    @Test
    fun `mpv output format is unknown until the output is open`() {
        assertNull(mpvOutputFormatClass(null))
        assertNull(mpvOutputFormatClass(""))
        assertNull(mpvOutputFormatClass("  "))
    }

    @Test
    fun `mpv pcm sample formats are pcm`() {
        assertEquals(AudioDelayFormatClass.PCM, mpvOutputFormatClass("s16"))
        assertEquals(AudioDelayFormatClass.PCM, mpvOutputFormatClass("floatp"))
        assertEquals(AudioDelayFormatClass.PCM, mpvOutputFormatClass("s32"))
    }

    @Test
    fun `mpv spdif formats are bitstream`() {
        assertEquals(AudioDelayFormatClass.BITSTREAM, mpvOutputFormatClass("spdif-ac3"))
        assertEquals(AudioDelayFormatClass.BITSTREAM, mpvOutputFormatClass("SPDIF-TRUEHD"))
        assertEquals(AudioDelayFormatClass.BITSTREAM, mpvOutputFormatClass("spdif-dtshd"))
    }

    @Test
    fun `mpv on bluetooth is pcm whatever the output reports`() {
        assertEquals(AudioDelayFormatClass.PCM, resolveMpvAudioDelayFormatClass(true, null))
        assertEquals(AudioDelayFormatClass.PCM, resolveMpvAudioDelayFormatClass(true, "spdif-eac3"))
        assertEquals(AudioDelayFormatClass.BITSTREAM, resolveMpvAudioDelayFormatClass(false, "spdif-eac3"))
        assertNull(resolveMpvAudioDelayFormatClass(false, null))
    }

    @Test
    fun `log names the class`() {
        assertEquals("pcm", audioDelayClassLogName(AudioDelayFormatClass.PCM))
        assertEquals("bitstream", audioDelayClassLogName(AudioDelayFormatClass.BITSTREAM))
        assertEquals("unknown", audioDelayClassLogName(null))
    }

    private fun resolve(
        outputConfigured: Boolean,
        iecActive: Boolean = false,
        iecOpenPending: Boolean = false,
        directPassthrough: Boolean = false
    ) = resolveAudioDelayFormatClass(
        isBluetooth = false,
        outputConfigured = outputConfigured,
        iecActive = iecActive,
        iecOpenPending = iecOpenPending,
        directPassthrough = directPassthrough
    )
}
