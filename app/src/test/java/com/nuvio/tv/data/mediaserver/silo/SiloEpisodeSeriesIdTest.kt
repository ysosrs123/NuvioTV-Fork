package com.nuvio.tv.data.mediaserver.silo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SiloEpisodeSeriesIdTest {
    @Test
    fun episodeIdLeadsToItsSeries() {
        assertEquals("series-tvdb-426845", seriesContentId("episode-tvdb-426845-2-4"))
        assertEquals("series-tmdb-1399", seriesContentId("episode-tmdb-1399-1-10"))
        assertEquals("series-imdb-tt0944947", seriesContentId("episode-imdb-tt0944947-3-2"))
    }

    @Test
    fun otherIdsAreNotEpisodes() {
        assertNull(seriesContentId("series-tvdb-426845"))
        assertNull(seriesContentId("movie-tmdb-603"))
        assertNull(seriesContentId("episode-tvdb-426845"))
    }
}
