package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Subtitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleReleaseMatchTest {
    private val release = "Sheriff.Country.S02E08.1080p.WEB-DL.HEVC.x265-MeGusta.mkv"

    @Test
    fun `the same group, source and resolution fit best`() {
        val exact = SubtitleReleaseMatch.score(release, "Sheriff.Country.S02E08.1080p.WEB-DL.HEVC.x265-MeGusta")
        val group = SubtitleReleaseMatch.score(release, "Sheriff.Country.S02E08.720p.HDTV.x264-MeGusta.srt")
        val bluray = SubtitleReleaseMatch.score(release, "Sheriff.Country.S02E08.1080p.BluRay.x264-OTHER.srt")
        val plain = SubtitleReleaseMatch.score(release, "English")
        assertEquals(7, exact)
        assertEquals(4, group)
        assertEquals(1, bluray)
        assertEquals(0, plain)
    }

    @Test
    fun `another episode is ruled out`() {
        assertEquals(SubtitleReleaseMatch.OTHER_EPISODE, SubtitleReleaseMatch.score(release, "Sheriff.Country.S02E09.1080p.WEB-DL-MeGusta"))
    }

    @Test
    fun `nothing to compare scores nothing`() {
        assertEquals(0, SubtitleReleaseMatch.score(null, "x"))
        assertEquals(0, SubtitleReleaseMatch.score(release, null))
        assertEquals(3, SubtitleReleaseMatch.score("Film.2023.1080p.WEB-DL", "Film.2023.1080p.WEB-DL"))
    }

    @Test
    fun `the name comes from the label, else the file in the address`() {
        val labelled = Subtitle("a", "https://subs/x.srt", "eng", "SubPool", null, label = "Show.S01E01.1080p-GRP")
        val unlabelled = Subtitle("b", "https://subs/Show.S01E01.720p-GRP.srt?k=1", "eng", "SubPool", null)
        assertEquals("Show.S01E01.1080p-GRP", SubtitleReleaseMatch.nameOf(labelled))
        assertEquals("Show.S01E01.720p-GRP.srt", SubtitleReleaseMatch.nameOf(unlabelled))
    }

    @Test
    fun `translation prefers the subtitle made for this release, after the viewer's own pick`() {
        val first = Subtitle("1", "https://subs/Sheriff.Country.S02E08.1080p.BluRay.x264-OTHER.srt", "eng", "OpenSubtitles", null)
        val match = Subtitle("2", "https://subs/Sheriff.Country.S02E08.1080p.WEB-DL.x265-MeGusta.srt", "eng", "SubPool", null)
        val order = listOf("OpenSubtitles", "SubPool")
        assertEquals(match, englishSourcesInOrder(listOf(first, match), null, order, release).first())
        assertEquals(first, englishSourcesInOrder(listOf(first, match), null, order, null).first())
        assertEquals(first, englishSourcesInOrder(listOf(first, match), first, order, release).first())
        assertTrue(englishSourcesInOrder(listOf(first, match), null, order, release).size == 2)
    }
}
