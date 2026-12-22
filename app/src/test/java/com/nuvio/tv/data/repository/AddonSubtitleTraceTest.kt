package com.nuvio.tv.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonSubtitleTraceTest {
    @Test
    fun episodeRequestCarriesTheFileDetails() {
        val path = subtitleRequestPath(
            type = "series",
            id = "tt43650419:1:11",
            videoHash = "cbccb1b6fc8ad841",
            videoSize = 608360343L,
            filename = "[Doomdos] - Magic Repo Man_ Dumped by My Party, I'll Cash In!.mkv"
        )

        assertEquals(
            "/subtitles/series/tt43650419%3A1%3A11/videoHash=cbccb1b6fc8ad841&videoSize=608360343" +
                "&filename=%5BDoomdos%5D%20-%20Magic%20Repo%20Man_%20Dumped%20by%20My%20Party%2C%20I%27ll%20Cash%20In%21.mkv.json",
            path
        )
    }

    @Test
    fun requestWithoutFileDetailsHasNoExtraSegment() {
        assertEquals("/subtitles/movie/tt0111161.json", subtitleRequestPath("movie", "tt0111161", null, null, null))
    }

    @Test
    fun drainReturnsTheNewestLinesOnce() {
        AddonSubtitleTrace.drain()
        repeat(AddonSubtitleTrace.MAX_LINES + 3) { AddonSubtitleTrace.note("line $it") }

        val lines = AddonSubtitleTrace.drain()

        assertEquals(AddonSubtitleTrace.MAX_LINES, lines.size)
        assertEquals("line 3", lines.first())
        assertTrue(AddonSubtitleTrace.drain().isEmpty())
    }

    @Test
    fun longPathIsShortened() {
        val line = AddonSubtitleTrace.answered("SubDL", 0, 0, 900L, "/subtitles/series/" + "x".repeat(1000))

        assertTrue(line.startsWith("ADDON_SUBS addon=SubDL result=ok items=0 kept=0 exact=0 ms=900 path=/subtitles/series/"))
        assertTrue(line.length < 450)
    }
}
