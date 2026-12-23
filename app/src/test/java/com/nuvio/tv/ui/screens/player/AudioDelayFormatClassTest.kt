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
        assertEquals("$route|dolby_digital", audioDelayClassKey(route, AudioDelayFormatClass.DOLBY_DIGITAL))
        assertEquals("$route|hd", audioDelayClassKey(route, AudioDelayFormatClass.HD))
    }

    @Test
    fun `a value saved for the class wins over the route value`() {
        assertEquals(80, resolveStoredAudioDelayMs(classMs = 80, sharedMs = 40, routeMs = 120))
    }

    @Test
    fun `without a class value the route value applies`() {
        assertEquals(120, resolveStoredAudioDelayMs(classMs = null, sharedMs = null, routeMs = 120))
    }

    @Test
    fun `a class value of 0 wins over a route value`() {
        assertEquals(0, resolveStoredAudioDelayMs(classMs = 0, sharedMs = 40, routeMs = 120))
    }

    @Test
    fun `nothing saved gives no delay`() {
        assertEquals(0, resolveStoredAudioDelayMs(classMs = null, sharedMs = null, routeMs = null))
    }

    @Test
    fun `each class names the others`() {
        assertEquals(listOf(AudioDelayFormatClass.DOLBY_DIGITAL, AudioDelayFormatClass.HD), AudioDelayFormatClass.PCM.others)
        assertEquals(listOf(AudioDelayFormatClass.PCM, AudioDelayFormatClass.HD), AudioDelayFormatClass.DOLBY_DIGITAL.others)
    }

    @Test
    fun `an old value shared by all bitstreams is where both groups start, 0 included`() {
        assertEquals("$route|bitstream", sharedBitstreamKey(route, AudioDelayFormatClass.DOLBY_DIGITAL))
        assertEquals("$route|bitstream", sharedBitstreamKey(route, AudioDelayFormatClass.HD))
        assertNull(sharedBitstreamKey(route, AudioDelayFormatClass.PCM))
        assertEquals(75, resolveStoredAudioDelayMs(classMs = null, sharedMs = 75, routeMs = 120))
        assertEquals(0, resolveStoredAudioDelayMs(classMs = null, sharedMs = 0, routeMs = 120))
    }

    @Test
    fun `the class follows what is sent`() {
        fun sent(mime: String?) = resolve(outputConfigured = true, iecActive = true, sentMime = mime)
        assertEquals(AudioDelayFormatClass.DOLBY_DIGITAL, sent("audio/ac3"))
        assertEquals(AudioDelayFormatClass.DOLBY_DIGITAL, sent("audio/eac3"))
        assertEquals(AudioDelayFormatClass.DOLBY_DIGITAL, sent("audio/eac3-joc"))
        assertEquals(AudioDelayFormatClass.HD, sent("audio/true-hd"))
        assertEquals(AudioDelayFormatClass.HD, sent("audio/vnd.dts"))
        assertEquals(AudioDelayFormatClass.HD, sent("audio/vnd.dts.hd"))
        assertNull(sent(null))
    }

    @Test
    fun `the other class keeps the route value from before a change`() {
        assertEquals(120, AudioDelayRouteDataStore.otherClassPinMs(otherClassMs = null, sharedMs = null, routeMs = 120))
        assertEquals(0, AudioDelayRouteDataStore.otherClassPinMs(otherClassMs = null, sharedMs = null, routeMs = null))
        assertEquals(75, AudioDelayRouteDataStore.otherClassPinMs(otherClassMs = null, sharedMs = 75, routeMs = 120))
        assertEquals(0, AudioDelayRouteDataStore.otherClassPinMs(otherClassMs = null, sharedMs = 0, routeMs = 120))
    }

    @Test
    fun `a value the other class already has is left alone`() {
        assertNull(AudioDelayRouteDataStore.otherClassPinMs(otherClassMs = 40, sharedMs = 75, routeMs = 120))
        assertNull(AudioDelayRouteDataStore.otherClassPinMs(otherClassMs = 0, sharedMs = 75, routeMs = 120))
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
                directPassthrough = false,
                sentMime = null
            )
        )
    }

    @Test
    fun `a reading counts only on the route it was taken on`() {
        val reading = AudioDelayClassReading(route, AudioDelayFormatClass.HD)
        assertEquals(AudioDelayFormatClass.HD, knownAudioDelayFormatClass(route, false, reading))
        assertNull(knownAudioDelayFormatClass("type:hdmi|name:lg_tv", false, reading))
        assertNull(knownAudioDelayFormatClass(route, false, null))
    }

    @Test
    fun `output class follows the open output`() {
        assertNull(resolve(outputConfigured = false))
        assertEquals(AudioDelayFormatClass.PCM, resolve(outputConfigured = true))
        assertEquals(AudioDelayFormatClass.HD, resolve(outputConfigured = true, directPassthrough = true))
        assertEquals(AudioDelayFormatClass.HD, resolve(outputConfigured = true, iecActive = true))
    }

    @Test
    fun `output class waits while the IEC output is about to open`() {
        assertNull(resolve(outputConfigured = true, iecOpenPending = true))
        assertEquals(
            AudioDelayFormatClass.HD,
            resolve(outputConfigured = true, iecOpenPending = true, iecActive = true)
        )
    }

    @Test
    fun `unknown to known re-applies`() {
        assertTrue(shouldReapplyAudioDelayClass(null, AudioDelayFormatClass.PCM))
        assertTrue(shouldReapplyAudioDelayClass(null, AudioDelayFormatClass.HD))
    }

    @Test
    fun `same class does not re-apply`() {
        assertFalse(shouldReapplyAudioDelayClass(AudioDelayFormatClass.PCM, AudioDelayFormatClass.PCM))
        assertFalse(shouldReapplyAudioDelayClass(AudioDelayFormatClass.HD, AudioDelayFormatClass.HD))
    }

    @Test
    fun `class change re-applies`() {
        assertTrue(shouldReapplyAudioDelayClass(AudioDelayFormatClass.HD, AudioDelayFormatClass.PCM))
        assertTrue(shouldReapplyAudioDelayClass(AudioDelayFormatClass.PCM, AudioDelayFormatClass.HD))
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
        assertEquals(AudioDelayFormatClass.DOLBY_DIGITAL, mpvOutputFormatClass("spdif-ac3"))
        assertEquals(AudioDelayFormatClass.HD, mpvOutputFormatClass("SPDIF-TRUEHD"))
        assertEquals(AudioDelayFormatClass.HD, mpvOutputFormatClass("spdif-dtshd"))
    }

    @Test
    fun `mpv on bluetooth is pcm whatever the output reports`() {
        assertEquals(AudioDelayFormatClass.PCM, resolveMpvAudioDelayFormatClass(true, null))
        assertEquals(AudioDelayFormatClass.PCM, resolveMpvAudioDelayFormatClass(true, "spdif-eac3"))
        assertEquals(AudioDelayFormatClass.DOLBY_DIGITAL, resolveMpvAudioDelayFormatClass(false, "spdif-eac3"))
        assertNull(resolveMpvAudioDelayFormatClass(false, null))
    }

    @Test
    fun `log names the class`() {
        assertEquals("pcm", audioDelayClassLogName(AudioDelayFormatClass.PCM))
        assertEquals("hd", audioDelayClassLogName(AudioDelayFormatClass.HD))
        assertEquals("unknown", audioDelayClassLogName(null))
    }

    private fun resolve(
        outputConfigured: Boolean,
        iecActive: Boolean = false,
        iecOpenPending: Boolean = false,
        directPassthrough: Boolean = false,
        sentMime: String? = "audio/true-hd"
    ) = resolveAudioDelayFormatClass(
        isBluetooth = false,
        outputConfigured = outputConfigured,
        iecActive = iecActive,
        iecOpenPending = iecOpenPending,
        directPassthrough = directPassthrough,
        sentMime = sentMime
    )
}
