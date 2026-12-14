package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubtitleRowMetaTest {
    @Test
    fun `a second line that repeats the title is left out`() {
        val label = "Synced to video · Titlovi · Latin · 1080p.REPACK.WEB.DL.AAC5.1.H.264"
        assertNull(subtitleRowMeta(label, "$label - SubHub"))
    }

    @Test
    fun `spacing and case differences still count as a repeat`() {
        assertNull(subtitleRowMeta("  Syncs when picked ·  OpenSubtitles ", "syncs when picked · opensubtitles - SubHub"))
    }

    @Test
    fun `a second line with new information stays`() {
        assertEquals("1080p.WEB-DL", subtitleRowMeta("1080p.WEB-DL", "English - OpenSubtitles"))
    }

    @Test
    fun `a blank second line is left out`() {
        assertNull(subtitleRowMeta("  ", "English - OpenSubtitles"))
        assertNull(subtitleRowMeta(null, "English - OpenSubtitles"))
    }
}
