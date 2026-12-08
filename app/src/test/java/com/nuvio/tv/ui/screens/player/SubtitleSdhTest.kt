package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import com.nuvio.tv.domain.model.Subtitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleSdhTest {
    @Test fun `every SDH marker is read as a whole word in any case`() {
        listOf(
            "English SDH", "eng.sdh.srt", "[sdh]", "SHD", "HoH", "English CC", "cc", "Hard of Hearing",
            "Hearing Impaired", "hearing-impaired", "hearing_impaired", "HearingImpaired", "Closed Captions",
            "closed-caption", "closed_captions", "sdh2"
        ).forEach { assertTrue(it, SubtitleSdh.isSdhLabel(it)) }
        listOf("English", "Accent", "Ashdown", "EnglishSDH", "mishearing", "Forced", "hi", "", null)
            .forEach { assertFalse(it.toString(), SubtitleSdh.isSdhLabel(it)) }
    }

    @Test fun `common SDH words in other languages count too`() {
        listOf("Deutsch (Hörgeschädigte)", "fr.sourds.srt", "Français malentendants", "Español sordos", "Português surdos", "Italiano non udenti")
            .forEach { assertTrue(it, SubtitleSdh.isSdhLabel(it)) }
        listOf("Sordostro", "unsourdsy").forEach { assertFalse(it, SubtitleSdh.isSdhLabel(it)) }
    }

    @Test fun `a built in track is SDH by its role flag or its label`() {
        assertTrue(SubtitleSdh.isBuiltIn(C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND, "English"))
        assertTrue(SubtitleSdh.isBuiltIn(C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND, null))
        assertTrue(SubtitleSdh.isBuiltIn(0, "English SDH"))
        assertFalse(SubtitleSdh.isBuiltIn(C.ROLE_FLAG_SUBTITLE, "English"))
    }

    private fun addon(id: String, label: String?, url: String = "https://subs.example/$id.srt") =
        Subtitle(id = id, url = url, lang = "en", addonName = "Addon", addonLogo = null, label = label)

    @Test fun `an addon subtitle is SDH by its label only`() {
        assertTrue(SubtitleSdh.isAddon(addon("1", "English SDH")))
        assertFalse(SubtitleSdh.isAddon(addon("en-sdh", "English", url = "https://subs.example/en.sdh.srt")))
        assertFalse(SubtitleSdh.isAddon(addon("2", null)))
    }

    @Test fun `SDH first ordering is stable and only applies when asked`() {
        val plain = addon("1", "English")
        val sdh = addon("2", "English SDH")
        val french = addon("3", "French")
        val frenchSdh = addon("4", "French CC")
        val list = listOf(plain, sdh, french, frenchSdh)
        assertEquals(listOf(sdh, frenchSdh, plain, french), SubtitleSdh.orderSdhFirst(list, preferSdh = true) { false })
        assertEquals(list, SubtitleSdh.orderSdhFirst(list, preferSdh = false) { false })
    }

    @Test fun `SDH first ordering never moves a forced add-on up`() {
        val forcedSdh = addon("1", "English [CC] (Forced)")
        val plain = addon("2", "English")
        val sdh = addon("3", "English SDH")
        val list = listOf(forcedSdh, plain, sdh)
        assertEquals(listOf(sdh, forcedSdh, plain), SubtitleSdh.orderSdhFirst(list, preferSdh = true, isForced = ::addonSubtitleIsForced))
    }
}
