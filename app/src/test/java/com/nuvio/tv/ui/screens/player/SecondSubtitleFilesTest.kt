package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Subtitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecondSubtitleFilesTest {
    private fun file(url: String, lang: String, addon: String, stream: Boolean = false) =
        Subtitle(id = url, url = url, lang = lang, addonName = addon, addonLogo = null, isStreamProvided = stream)

    @Test
    fun `every plain file of a language is offered, the stream's own and the add-on order first`() {
        val files = secondSubtitleFiles(
            listOf(
                file("a.srt", "eng", "SubDL"), file("b.srt", "en", "OpenSubtitles"), file("c.ass", "eng", "OpenSubtitles"),
                file("d.srt", "eng", "", stream = true), file("a.srt", "eng", "SubDL"), file("e.srt", "fre", "SubDL")
            ),
            listOf("OpenSubtitles", "SubDL")
        )
        assertEquals(listOf("d.srt", "b.srt", "a.srt"), files.getValue(normalizeOverlayLanguageKey("eng")).map { it.url })
        assertEquals(1, files.getValue(normalizeOverlayLanguageKey("fre")).size)
        assertEquals(2, files.size)
    }

    @Test
    fun `the delay moves in steps, stays in range and goes back to 0`() {
        assertEquals(100, secondDelayAfter(0, SUBTITLE_DELAY_STEP_MS))
        assertEquals(-100, secondDelayAfter(0, -SUBTITLE_DELAY_STEP_MS))
        assertEquals(SUBTITLE_DELAY_MAX_MS, secondDelayAfter(SUBTITLE_DELAY_MAX_MS, SUBTITLE_DELAY_STEP_MS))
        assertEquals(0, secondDelayAfter(700, null))
        assertEquals(listOf("0 s", "+0.4 s", "-1.2 s"), listOf(0, 400, -1200).map(::secondDelayText))
    }

    @Test
    fun `a language stays marked whichever of its files is on`() {
        val first = file("a.srt", "eng", "SubDL")
        val other = file("b.srt", "eng", "SubDL")
        val option = SecondSubtitleOption(SecondSubtitleChoice.Human(first), "English", language = normalizeOverlayLanguageKey("eng"), files = listOf(first, other))
        assertTrue(option.isChosen(SecondSubtitleChoice.Human(other)))
        assertFalse(option.isChosen(SecondSubtitleChoice.Off))
        assertFalse(option.isChosen(SecondSubtitleChoice.Human(file("c.srt", "fre", "SubDL"))))
    }
}
