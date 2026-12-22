package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SilentHdmiBoxTest {

    @Test
    fun playbackBox_isAnHdmiCecPlayerThatIsNotATv() {
        assertTrue(SilentHdmiBox.isPlaybackBox(tvBox = true, manufacturer = "realtek", hdmiDeviceType = "4"))
        assertTrue(SilentHdmiBox.isPlaybackBox(tvBox = true, manufacturer = "Amlogic", hdmiDeviceType = "4, 5"))
        assertFalse("a TV panel", SilentHdmiBox.isPlaybackBox(true, "TCL", "0"))
        assertFalse("a TV that also plays", SilentHdmiBox.isPlaybackBox(true, "Sony", "0,4"))
        assertTrue("no HDMI-CEC type on Android 7: the Zidoo", SilentHdmiBox.isPlaybackBox(true, "realtek", null, sdkInt = 25))
        assertTrue("no HDMI-CEC type on Android 9", SilentHdmiBox.isPlaybackBox(true, "realtek", null, sdkInt = 28))
        assertFalse("no HDMI-CEC type on Android 10, could be a TV", SilentHdmiBox.isPlaybackBox(true, "realtek", null, sdkInt = 29))
        assertFalse("a TV on Android 7", SilentHdmiBox.isPlaybackBox(true, "TCL", "0", sdkInt = 25))
        assertFalse("Fire TV on Android 7", SilentHdmiBox.isPlaybackBox(true, "Amazon", null, sdkInt = 25))
        assertFalse("a tablet", SilentHdmiBox.isPlaybackBox(false, "Xiaomi", "4"))
        assertFalse("Fire TV: speaker means HDMI sound is off", SilentHdmiBox.isPlaybackBox(true, "Amazon", "4"))
    }

    @Test
    fun zidooZ9s_manualSwitchesThatAreOnCountAsTaken() {
        // Fork issue 150: route=type:built_in_speaker|name:zidoo_z9s, outputTakes=[], surroundMode=MANUAL, Android 7.
        val added = SilentHdmiBox.manualEncodings(
            allowAc3 = true,
            allowEac3 = true,
            allowDts = true,
            allowDtsHd = true,
            reported = emptySet(),
            playbackBox = true,
            sdkInt = 25
        )
        assertEquals(setOf(C.ENCODING_AC3, C.ENCODING_E_AC3, C.ENCODING_DTS, C.ENCODING_DTS_HD), added)
    }

    @Test
    fun atmosForm_isAddedOnlyFromAndroid9() {
        val below = SilentHdmiBox.manualEncodings(true, true, false, false, reported = emptySet(), playbackBox = true, sdkInt = 27)
        val from = SilentHdmiBox.manualEncodings(true, true, false, false, reported = emptySet(), playbackBox = true, sdkInt = 28)
        assertFalse(C.ENCODING_E_AC3_JOC in below)
        assertTrue(C.ENCODING_E_AC3 in below)
        assertTrue(C.ENCODING_E_AC3_JOC in from)
    }

    @Test
    fun switchesTurnedOff_areNotAdded() {
        val added = SilentHdmiBox.manualEncodings(
            allowAc3 = true,
            allowEac3 = false,
            allowDts = false,
            allowDtsHd = true,
            reported = emptySet(),
            playbackBox = true
        )
        assertEquals(setOf(C.ENCODING_AC3, C.ENCODING_DTS, C.ENCODING_DTS_HD), added)
    }

    @Test
    fun anOutputThatListsAnyFormat_isTrustedAsItIs() {
        assertTrue(
            SilentHdmiBox.manualEncodings(true, true, true, true, reported = setOf(C.ENCODING_AC3), playbackBox = true)
                .isEmpty()
        )
    }

    @Test
    fun notAPlaybackBox_nothingIsAdded() {
        assertTrue(SilentHdmiBox.manualEncodings(true, true, true, true, reported = emptySet(), playbackBox = false).isEmpty())
    }

    @Test
    fun onlyASpeakerLabelledRouteQualifies() {
        assertTrue(SilentHdmiBox.speakerLabelled("type:built_in_speaker|name:zidoo_z9s"))
        assertFalse(SilentHdmiBox.speakerLabelled("type:hdmi|name:zidoo_z9s"))
        assertFalse(SilentHdmiBox.speakerLabelled("type:bluetooth_a2dp|name:buds"))
        assertFalse(SilentHdmiBox.speakerLabelled(null))
    }

    @Test
    fun widen_addsTheEncodingsAndKeepsPcm() {
        val encodings = SilentHdmiBox.widenedEncodings(emptySet(), setOf(C.ENCODING_AC3, C.ENCODING_E_AC3)).toList()
        assertEquals(listOf(C.ENCODING_PCM_16BIT, C.ENCODING_AC3, C.ENCODING_E_AC3), encodings)
        assertEquals("room for 5.1 and 7.1 bitstreams, as Force AC-3 has", 8, SilentHdmiBox.widenedChannels(2))
        assertEquals(10, SilentHdmiBox.widenedChannels(10))
    }

    private fun decide(
        manualMode: Boolean = true,
        routeKey: String? = ZIDOO,
        reported: Set<Int> = emptySet(),
        hdmiDeviceType: String? = "4",
        manufacturer: String = "realtek",
        allowTrueHd: Boolean = true,
        others: Boolean = true,
        sdkInt: Int = 25,
        tvBox: Boolean = true,
        bluetooth: Boolean = false
    ) = SilentHdmiBox.decide(
        manualMode = manualMode,
        bluetooth = bluetooth,
        routeKey = routeKey,
        reported = reported,
        tvBox = tvBox,
        manufacturer = manufacturer,
        hdmiDeviceType = hdmiDeviceType,
        allowAc3 = others,
        allowEac3 = others,
        allowTrueHd = allowTrueHd,
        allowDts = others,
        allowDtsHd = others,
        sdkInt = sdkInt
    )

    @Test
    fun zidooInManualMode_getsTheFormatsAndTheIecCheck() {
        val d = decide()
        assertEquals(4, d.added.size)
        assertTrue(d.probeIec)
        assertEquals("audio_manual_formats added=5,6,7,8 iecCheck=true hdmiType=4 route=built_in_speaker", d.line)
    }

    @Test
    fun automaticMode_changesNothing_noIecCheck() {
        // Amlogic clone boxes (Q5, XS97 S3, SuperBOX S6 Ultra) and a Shield whose route flips to speaker.
        val d = decide(manualMode = false)
        assertTrue(d.added.isEmpty())
        assertFalse(d.probeIec)
        assertEquals(null, d.line)
    }

    @Test
    fun anyFormatListed_changesNothing_noIecCheck() {
        val d = decide(reported = setOf(C.ENCODING_AC3, C.ENCODING_E_AC3))
        assertTrue(d.added.isEmpty())
        assertFalse(d.probeIec)
    }

    @Test
    fun hdmiRoute_orFireTv_changesNothing() {
        assertFalse(decide(routeKey = "type:hdmi|name:am9_pro").probeIec)
        assertFalse(decide(manufacturer = "Amazon").probeIec)
    }

    @Test
    fun noHdmiCecType_onAndroid9OrOlder_getsTheFormats() {
        val d = decide(hdmiDeviceType = null)
        assertTrue(d.added.contains(C.ENCODING_AC3))
        assertTrue(d.added.contains(C.ENCODING_E_AC3))
        assertTrue(d.probeIec)
        assertEquals(true, d.line?.contains("hdmiType=none route=built_in_speaker"))
    }

    @Test
    fun noHdmiCecType_onAndroid10OrNewer_isHeldAndSaysSo() {
        val d = decide(hdmiDeviceType = null, sdkInt = 29)
        assertTrue(d.added.isEmpty())
        assertFalse(d.probeIec)
        assertEquals(
            "audio_manual_formats skipped reason=held_tv_type sdk=29 hdmiType=none route=built_in_speaker listed=[]",
            d.line
        )
    }

    @Test
    fun onlyTrueHdOn_checksIecButAddsNothing() {
        val d = decide(others = false)
        assertTrue(d.added.isEmpty())
        assertTrue(d.probeIec)
        assertFalse(decide(others = false, allowTrueHd = false).probeIec)
    }

    @Test
    fun tvBox_leanbackOrTvModeOrTvFeature_onAnyAndroid() {
        assertTrue(SilentHdmiBox.isTvBox(true, false, false, touchscreen = false, sdkInt = 33))
        assertTrue(SilentHdmiBox.isTvBox(false, true, false, touchscreen = false, sdkInt = 33))
        assertTrue(SilentHdmiBox.isTvBox(false, false, true, touchscreen = false, sdkInt = 33))
        assertTrue("TV ui mode even with a touch panel", SilentHdmiBox.isTvBox(false, true, false, touchscreen = true, sdkInt = 25))
    }

    @Test
    fun tvBox_noTouchscreen_onlyOnAndroid9OrOlder() {
        assertTrue("Zidoo Z9S, Android 7", SilentHdmiBox.isTvBox(false, false, false, touchscreen = false, sdkInt = 25))
        assertTrue(SilentHdmiBox.isTvBox(false, false, false, touchscreen = false, sdkInt = 28))
        assertFalse(SilentHdmiBox.isTvBox(false, false, false, touchscreen = false, sdkInt = 29))
        assertFalse(SilentHdmiBox.isTvBox(false, false, false, touchscreen = false, sdkInt = 30))
    }

    @Test
    fun hdmiPlaybackDevice_isATvBoxEvenWithATouchscreen() {
        assertTrue("Zidoo Z9S firmware that declares touch", SilentHdmiBox.isTvBox(false, false, false, touchscreen = true, sdkInt = 25, hdmiDeviceType = "4"))
        assertTrue(SilentHdmiBox.isTvBox(false, false, false, touchscreen = true, sdkInt = 34, hdmiDeviceType = "4, 5"))
        assertFalse("a TV", SilentHdmiBox.isTvBox(false, false, false, touchscreen = true, sdkInt = 25, hdmiDeviceType = "0"))
        assertFalse(SilentHdmiBox.isTvBox(false, false, false, touchscreen = true, sdkInt = 25, hdmiDeviceType = "0,4"))
        assertFalse(SilentHdmiBox.isTvBox(false, false, false, touchscreen = true, sdkInt = 25, hdmiDeviceType = null))
    }

    @Test
    fun phonesAndTablets_areNeverATvBox() {
        assertFalse(SilentHdmiBox.isTvBox(false, false, false, touchscreen = true, sdkInt = 25))
        assertFalse(SilentHdmiBox.isTvBox(false, false, false, touchscreen = true, sdkInt = 28))
        assertFalse(SilentHdmiBox.isTvBox(false, false, false, touchscreen = true, sdkInt = 34))
    }

    @Test
    fun zidooWithoutLeanback_getsTheFormats() {
        val tvBox = SilentHdmiBox.isTvBox(leanback = false, uiModeTelevision = false, televisionFeature = false, touchscreen = false, sdkInt = 25)
        val d = decide(hdmiDeviceType = null, tvBox = tvBox)
        assertEquals(setOf(C.ENCODING_AC3, C.ENCODING_E_AC3, C.ENCODING_DTS, C.ENCODING_DTS_HD), d.added)
        assertTrue(d.probeIec)
        assertEquals("audio_manual_formats added=5,6,7,8 iecCheck=true hdmiType=none route=built_in_speaker", d.line)
    }

    @Test
    fun notATvBox_isSkippedAndSaysWhy() {
        val d = decide(hdmiDeviceType = null, tvBox = false)
        assertTrue(d.added.isEmpty())
        assertFalse(d.probeIec)
        assertEquals(
            "audio_manual_formats skipped reason=not_tv sdk=25 hdmiType=none route=built_in_speaker listed=[]",
            d.line
        )
    }

    @Test
    fun skippedReasons() {
        assertEquals(true, decide(bluetooth = true).line?.contains("reason=bluetooth"))
        val hdmi = decide(routeKey = "type:hdmi|name:am9_pro").line.orEmpty()
        assertTrue(hdmi, hdmi.contains("reason=route ") && hdmi.contains(" route=hdmi "))
        assertEquals(true, decide(reported = setOf(C.ENCODING_AC3)).line?.contains("reason=listed"))
        assertEquals(true, decide(reported = setOf(C.ENCODING_AC3)).line?.endsWith("listed=[5]"))
        assertEquals(true, decide(hdmiDeviceType = "0,4").line?.contains("reason=held_tv_type"))
        assertEquals(true, decide(manufacturer = "Amazon").line?.contains("reason=held_tv_type"))
    }

    @Test
    fun sinkPath_manualFormatsArePinnedOffLeanback() {
        val added = setOf(C.ENCODING_AC3, C.ENCODING_E_AC3)
        assertEquals(SilentHdmiBox.SinkPath.PINNED, SilentHdmiBox.sinkPath(false, false, leanback = false, manualAdded = added))
        assertEquals(SilentHdmiBox.SinkPath.PINNED, SilentHdmiBox.sinkPath(false, false, leanback = true, manualAdded = emptySet()))
        assertEquals("phones and tablets keep the live receiver", SilentHdmiBox.SinkPath.LIVE, SilentHdmiBox.sinkPath(false, false, false, emptySet()))
        assertEquals(SilentHdmiBox.SinkPath.BLUETOOTH_PCM, SilentHdmiBox.sinkPath(true, true, true, added))
        assertEquals(SilentHdmiBox.SinkPath.FORCE_AC3, SilentHdmiBox.sinkPath(false, true, false, added))
    }

    private companion object {
        const val ZIDOO = "type:built_in_speaker|name:zidoo_z9s"
    }

    @Test
    fun speakerRouteIecCheck_onlyOnATvBox() {
        assertTrue(SilentHdmiBox.probeOnSpeakerRoute(iecCheck = true, tvBox = true))
        assertFalse(SilentHdmiBox.probeOnSpeakerRoute(iecCheck = true, tvBox = false))
        assertFalse(SilentHdmiBox.probeOnSpeakerRoute(iecCheck = false, tvBox = true))
    }
}
