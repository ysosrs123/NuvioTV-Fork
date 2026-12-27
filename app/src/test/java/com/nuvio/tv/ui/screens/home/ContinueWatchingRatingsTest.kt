package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.data.local.CachedInProgressItem
import com.nuvio.tv.domain.model.ScoreSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ContinueWatchingRatingsTest {

    private fun card(type: String, source: String?) = CachedInProgressItem(
        contentId = "tt1", contentType = type, name = "A", poster = null, backdrop = null, logo = null, videoId = "tt1",
        season = null, episode = null, episodeTitle = null, position = 1, duration = 2, lastWatched = 3,
        progressPercent = null, episodeImdbRating = 6.8f, scoreSource = source
    )

    @Test
    fun `a film shows IMDb first, then its own score, then TMDB`() {
        assertEquals(7.4f to ScoreSource.IMDB, filmScore(7.4, 7.0f, ScoreSource.IMDB, 6.8))
        assertEquals(7.0f to ScoreSource.IMDB, filmScore(null, 7.0f, ScoreSource.IMDB, 6.8))
        assertEquals(6.8f to ScoreSource.TMDB, filmScore(null, null, ScoreSource.IMDB, 6.8))
        assertNull(filmScore(null, null, ScoreSource.IMDB, 0.0))
        assertNull(filmScore(null, null, ScoreSource.IMDB, null))
    }

    @Test
    fun `a film stored without its source shows nothing until it is asked again`() {
        assertNull(card("movie", null).knownScore())
        assertEquals(6.8f, card("movie", "TMDB").knownScore())
        assertEquals(ScoreSource.TMDB, card("movie", "TMDB").knownScoreSource())
    }

    @Test
    fun `an episode stored before the source was kept has IMDb's rating`() {
        assertEquals(6.8f, card("series", null).knownScore())
        assertEquals(ScoreSource.IMDB, card("series", null).knownScoreSource())
    }
}
