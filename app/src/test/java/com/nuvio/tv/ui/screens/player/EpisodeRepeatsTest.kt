package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class EpisodeRepeatsTest {
    private fun ep(id: String, season: Int?, episode: Int?, thumb: String? = null, overview: String? = null) = Video(
        id = id, title = "Killer Frost", released = "2016-11-22", thumbnail = thumb,
        season = season, episode = episode, overview = overview
    )

    @Test
    fun `a list without repeats comes back as it is`() {
        val videos = listOf(ep("a", 3, 6), ep("b", 3, 7))
        assertSame(videos, episodesWithoutRepeats(videos))
    }

    @Test
    fun `identical copies of one episode leave one row`() {
        val videos = listOf(ep("a", 3, 6), ep("x", 3, 7), ep("x", 3, 7), ep("x", 3, 7), ep("b", 3, 8))
        assertEquals(listOf("a", "x", "b"), episodesWithoutRepeats(videos).map { it.id })
    }

    @Test
    fun `the copy with the most details wins, and the one playing wins over that`() {
        val bare = ep("bare", 3, 7)
        val full = ep("full", 3, 7, thumb = "t", overview = "o")
        assertEquals(listOf(full), episodesWithoutRepeats(listOf(bare, full)))
        assertEquals(listOf(bare), episodesWithoutRepeats(listOf(bare, full), playingId = "bare"))
    }

    @Test
    fun `videos without numbers are never merged`() {
        val videos = listOf(ep("s1", null, null), ep("s2", null, null), ep("e", 1, null))
        assertSame(videos, episodesWithoutRepeats(videos))
    }
}
