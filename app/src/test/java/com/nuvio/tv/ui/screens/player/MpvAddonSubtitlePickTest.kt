package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvAddonSubtitlePickTest {
    @Test
    fun pickingTheSubtitleStillLoadingKeepsThatLoad() {
        assertTrue(MpvAddonSubtitlePick.keepsLoading("pt-1|https://a/1.srt", true, "pt-1|https://a/1.srt"))
    }

    @Test
    fun anotherSubtitleOrAFinishedLoadStartsANewOne() {
        assertFalse(MpvAddonSubtitlePick.keepsLoading("pt-1|https://a/1.srt", true, "en-2|https://a/2.srt"))
        assertFalse(MpvAddonSubtitlePick.keepsLoading("pt-1|https://a/1.srt", false, "pt-1|https://a/1.srt"))
        assertFalse(MpvAddonSubtitlePick.keepsLoading(null, true, "pt-1|https://a/1.srt"))
    }

    @Test
    fun theSameSubtitlePickedForAnotherFileIsANewLoad() {
        val sub = "pt-1|https://a/1.srt"
        val first = MpvAddonSubtitlePick.key(sub, MpvMediaToken(core = 1, media = 4))
        assertTrue(MpvAddonSubtitlePick.keepsLoading(first, true, MpvAddonSubtitlePick.key(sub, MpvMediaToken(1, 4))))
        assertFalse(MpvAddonSubtitlePick.keepsLoading(first, true, MpvAddonSubtitlePick.key(sub, MpvMediaToken(1, 5))))
        assertFalse(MpvAddonSubtitlePick.keepsLoading(first, true, MpvAddonSubtitlePick.key(sub, MpvMediaToken(2, 4))))
        assertFalse(MpvAddonSubtitlePick.keepsLoading(first, true, MpvAddonSubtitlePick.key(sub, null)))
    }
}
