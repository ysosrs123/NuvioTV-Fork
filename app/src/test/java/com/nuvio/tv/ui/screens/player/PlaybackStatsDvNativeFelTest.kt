package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackStatsDvNativeFelTest {
    private fun off(elType: String?, elPresent: Boolean?, module: Boolean) =
        PlaybackStatsDv.profileRowText("7", elType, "OFF", "dvhe.07.06", false, elPresent, module)

    @Test fun felWithTheModuleLoadedSaysSo() {
        assertEquals("Profile 7.6 FEL · BL + EL · FEL via system module", off("FEL", true, true))
    }

    @Test fun felWithoutTheModuleClaimsOnlyWhatTheStreamShows() {
        assertEquals("Profile 7.6 FEL · BL + EL · EL decode not confirmed", off("FEL", true, false))
        assertEquals("Profile 7.6 FEL · MediaCodec · EL decode not confirmed", off("FEL", null, false))
        assertEquals("Profile 7.6 FEL · MediaCodec · EL decode not confirmed", off("FEL", false, true))
    }

    @Test fun melAndUnknownKeepTheOldWording() {
        assertEquals("Profile 7.6 MEL · MediaCodec", off("MEL", true, true))
        assertEquals("Profile 7.6 · MediaCodec", off("unknown", null, false))
        assertEquals("Profile 7.6 · MediaCodec", off(null, null, true))
        assertEquals("Profile 8 · native", PlaybackStatsDv.profileRowText("8", null, "OFF", "dvhe.08.06", false, true, true))
    }

    @Test fun otherModesIgnoreTheModule() {
        assertEquals("Profile 7.6 FEL · RPU + BL + EL",
            PlaybackStatsDv.profileRowText("7", "FEL", "NATIVE_FEL", "dvhe.07.06", false, true, true))
        assertEquals("Profile 7.6 FEL → 8.1",
            PlaybackStatsDv.profileRowText("7", "FEL", "DV81_LIBDOVI", "dvhe.07.06", true, true, true))
        assertEquals("Profile 7.6 FEL → HDR10 base layer",
            PlaybackStatsDv.profileRowText("7", "FEL", "HDR10_BASE_LAYER", "dvhe.07.06", false, true, true))
    }

    @Test fun detailRowsOnNativeFelAndOffForProfile7Only() {
        assertTrue(PlaybackStatsDv.showsDvDetail("7", "NATIVE_FEL"))
        assertTrue(PlaybackStatsDv.showsDvDetail(" 7 ", "OFF"))
        assertFalse(PlaybackStatsDv.showsDvDetail("8", "OFF"))
        assertFalse(PlaybackStatsDv.showsDvDetail("7", "DV81_LIBDOVI"))
        assertFalse(PlaybackStatsDv.showsDvDetail("7", "HDR10_BASE_LAYER"))
        assertFalse(PlaybackStatsDv.showsDvDetail(null, "OFF"))
    }

    @Test fun formatRowSplitsLayersOnlyWhenTheElIsThere() {
        assertTrue(PlaybackStatsDv.formatShowsLayers("NATIVE_FEL", null, null))
        assertTrue(PlaybackStatsDv.formatShowsLayers("OFF", "FEL", true))
        assertFalse(PlaybackStatsDv.formatShowsLayers("OFF", "FEL", null))
        assertFalse(PlaybackStatsDv.formatShowsLayers("OFF", "MEL", true))
        assertFalse(PlaybackStatsDv.formatShowsLayers("DV81_LIBDOVI", "FEL", true))
    }

    @Test fun probeRunsOnOffOnlyWhileTheStreamStaysDolbyVision() {
        assertTrue(PlaybackStatsDv.probesNativeProfile7("OFF", mappedToHevc = false, rewritesAllowed = true))
        assertFalse(PlaybackStatsDv.probesNativeProfile7("OFF", mappedToHevc = true, rewritesAllowed = true))
        assertFalse(PlaybackStatsDv.probesNativeProfile7("OFF", mappedToHevc = false, rewritesAllowed = false))
        for (mode in listOf("NATIVE_FEL", "DV81_LIBDOVI", "HDR10_BASE_LAYER", "STRIP_DV", "AUTO", null)) {
            assertFalse(PlaybackStatsDv.probesNativeProfile7(mode, mappedToHevc = false, rewritesAllowed = true))
        }
    }
}
