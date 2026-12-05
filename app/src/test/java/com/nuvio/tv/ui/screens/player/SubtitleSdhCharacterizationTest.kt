package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import com.nuvio.tv.ui.screens.player.autosync.AutomaticSubtitleSync
import com.nuvio.tv.ui.screens.player.autosync.ReferenceTrack
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pins how autosync's reference-track check and the next-episode add-on match read SDH labels.
 * Both now use [SubtitleSdh]; the "changed by #195" tests list every case that reads differently.
 */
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

    @Test fun `autosync reference check, changed by #195`() {
        assertEquals(false, autosync("EnglishSDH"))       // before #195: true (substring)
        assertEquals(false, autosync("Ashdown"))          // before #195: true ("shd" inside a word)
        assertEquals(true, autosync("English CC"))        // before #195: false (CC not checked)
        assertEquals(true, autosync("hearing_impaired"))  // before #195: false
        assertEquals(true, autosync("hearingimpaired"))   // before #195: false
        assertEquals(true, autosync("Hard of hearing"))   // before #195: false
        assertEquals(true, autosync("closed-captions"))   // before #195: false
    }

    @Test fun `next episode SDH bit, changed by #195`() {
        assertEquals(true, nextEpisodeSdh("en.shd.srt"))       // before #195: false
        assertEquals(true, nextEpisodeSdh("English HoH"))      // before #195: false
        assertEquals(true, nextEpisodeSdh("Closed Captions"))  // before #195: false
        assertEquals(false, nextEpisodeSdh("mishearing.srt"))  // before #195: true ("hearing" anywhere)
    }
}
