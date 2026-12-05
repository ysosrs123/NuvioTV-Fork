package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SilentHdmiBoxTest {

    @Test
    fun playbackBox_isAnHdmiCecPlayerThatIsNotATv() {
        assertTrue(SilentHdmiBox.isPlaybackBox(leanback = true, manufacturer = "realtek", hdmiDeviceType = "4"))
        assertTrue(SilentHdmiBox.isPlaybackBox(leanback = true, manufacturer = "Amlogic", hdmiDeviceType = "4, 5"))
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
        sdkInt: Int = 25
    ) = SilentHdmiBox.decide(
        manualMode = manualMode,
        bluetooth = false,
        routeKey = routeKey,
        reported = reported,
        leanback = true,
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
        assertEquals("audio_manual_formats held hdmiType=none route=built_in_speaker", d.line)
    }

    @Test
    fun onlyTrueHdOn_checksIecButAddsNothing() {
        val d = decide(others = false)
        assertTrue(d.added.isEmpty())
        assertTrue(d.probeIec)
        assertFalse(decide(others = false, allowTrueHd = false).probeIec)
    }

    private companion object {
        const val ZIDOO = "type:built_in_speaker|name:zidoo_z9s"
    }
}
