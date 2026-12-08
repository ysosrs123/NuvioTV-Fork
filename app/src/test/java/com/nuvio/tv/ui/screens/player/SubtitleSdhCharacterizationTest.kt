package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import com.nuvio.tv.ui.screens.player.autosync.AutomaticSubtitleSync
import com.nuvio.tv.ui.screens.player.autosync.ReferenceTrack
import org.junit.Assert.assertEquals
import org.junit.Test

/** How autosync's reference-track check and the next-episode add-on match read SDH labels. */
class SubtitleSdhCharacterizationTest {
    private fun autosync(label: String?, roleFlags: Int = 0) =
        AutomaticSubtitleSync.isSdhReferenceTrack(
            ReferenceTrack(key = "k", language = "en", cues = emptyList(), label = label, roleFlags = roleFlags)
        )

    private fun nextEpisodeSdh(text: String) = RememberedAddonSubtitleMatch.variantFlags(text) and 2 != 0

    @Test fun `autosync reference check, unchanged`() {
        mapOf(
            "English SDH" to true, "English (SDH)" to true, "eng.sdh.srt" to true, "HoH" to true, "SHD" to true,
            "Hearing Impaired" to true, "hearing-impaired" to true, "Closed Captions" to true, "sdh1" to true,
            "English" to false, "Forced" to false, "Accent" to false,
        ).forEach { (label, sdh) -> assertEquals(label, sdh, autosync(label)) }
        assertEquals(false, autosync(null))
        assertEquals(true, autosync("English", C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND))
    }

    @Test fun `next episode SDH bit, unchanged`() {
        mapOf(
            "en.sdh.srt" to true, "English SDH" to true, "English CC" to true, "ep2-hearing-impaired.srt" to true,
            "hearingimpaired" to true, "chicago-s01e02-english" to false, "accent.srt" to false,
            "https://subs.example/hi/ep2.srt" to false, "x_FORCED.srt" to false,
        ).forEach { (text, sdh) -> assertEquals(text, sdh, nextEpisodeSdh(text)) }
        assertEquals(3, RememberedAddonSubtitleMatch.variantFlags("x_forced_sdh.srt"))
    }

    @Test fun `autosync reference check reads whole words`() {
        assertEquals(false, autosync("EnglishSDH"))
        assertEquals(false, autosync("Ashdown"))
        assertEquals(true, autosync("English CC"))
        assertEquals(true, autosync("hearing_impaired"))
        assertEquals(true, autosync("hearingimpaired"))
        assertEquals(true, autosync("Hard of hearing"))
        assertEquals(true, autosync("closed-captions"))
    }

    @Test fun `next episode SDH bit reads whole words`() {
        assertEquals(true, nextEpisodeSdh("en.shd.srt"))
        assertEquals(true, nextEpisodeSdh("English HoH"))
        assertEquals(true, nextEpisodeSdh("Closed Captions"))
        assertEquals(false, nextEpisodeSdh("mishearing.srt"))
    }
}
