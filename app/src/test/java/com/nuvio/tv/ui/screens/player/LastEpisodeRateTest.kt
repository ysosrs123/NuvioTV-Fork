package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.player.FrameRateUtils
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LastEpisodeRateTest {

    @After
    fun forget() = FrameRateUtils.clearFrameRateCache()

    private fun key(name: String?, id: String? = "tt0944947", season: Int? = 1, episode: Int? = 2) =
        LastEpisodeRate.key(id, season, episode, name)

    @Test
    fun `two episodes of one release share a key`() {
        val first = key("A.Show.S01E01.The.Start.2160p.WEB-DL.DV.H.265-GRP.mkv")
        assertNotNull(first)
        assertEquals(first, key("A.Show.S01E02.2160p.WEB-DL.DV.H.265-GRP.mkv"))
        assertEquals(first, key("Season 1/A Show S01E03 Some Title 2160p WEB-DL DV H.265-grp.mkv"))
    }

    @Test
    fun `another group, size, source, season or show is another key`() {
        val first = key("A.Show.S01E01.2160p.WEB-DL.H.265-GRP.mkv")
        assertNotEquals(first, key("A.Show.S01E02.2160p.WEB-DL.H.265-OTHER.mkv"))
        assertNotEquals(first, key("A.Show.S01E02.1080p.WEB-DL.H.265-GRP.mkv"))
        assertNotEquals(first, key("A.Show.S01E02.2160p.HDTV.H.265-GRP.mkv"))
        assertNotEquals(first, key("A.Show.S01E02.2160p.WEB-DL.H.265-GRP.mkv", season = 2))
        assertNotEquals(first, key("A.Show.S01E02.2160p.WEB-DL.H.265-GRP.mkv", id = "tt1"))
    }

    @Test
    fun `nothing is assumed when the name does not tell the release`() {
        assertNull(key("A.Show.S01E01.mkv"))
        assertNull(key("A.Show.S01E01.2160p.WEB-DL.mkv"))
        assertNull(key("A.Show.S01E01.WEB-DL.H.265-GRP.mkv"))
        assertNull(key(null))
    }

    @Test
    fun `a film has no last episode`() {
        val name = "A.Film.2024.2160p.BluRay.REMUX-GRP.mkv"
        assertNull(key(name, season = null, episode = null))
        assertNull(key(name, id = null))
    }

    @Test
    fun `the next episode finds the rate the last one was played at`() {
        val played = key("A.Show.S01E01.1080p.HDTV.x264-GRP.mkv")!!
        LastEpisodeRate.keep(played, FrameRateUtils.FrameRateDetection(raw = 25f, snapped = 25f, videoWidth = 1920, videoHeight = 1080))
        assertEquals(25f, LastEpisodeRate.rate(key("A.Show.S01E02.1080p.HDTV.x264-GRP.mkv")!!)!!.raw, 0f)
        assertNull(LastEpisodeRate.rate(key("A.Show.S01E02.1080p.WEB-DL.x264-GRP.mkv")!!))
    }
}
