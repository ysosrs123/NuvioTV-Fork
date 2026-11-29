package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.core.tmdb.tmdbSeasonPosters
import com.nuvio.tv.data.remote.api.TmdbSeasonSummary
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.Video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class TmdbSeasonPostersTest {
    @Test
    fun `series details give one poster per season that has one`() {
        val posters = tmdbSeasonPosters(
            listOf(
                TmdbSeasonSummary(seasonNumber = 0, episodeCount = 3, posterPath = "/specials.jpg"),
                TmdbSeasonSummary(seasonNumber = 1, episodeCount = 10, posterPath = "/one.jpg"),
                TmdbSeasonSummary(seasonNumber = 2, episodeCount = 10, posterPath = " "),
                TmdbSeasonSummary(seasonNumber = null, episodeCount = 1, posterPath = "/lost.jpg")
            )
        )

        assertEquals(
            mapOf(
                0 to "https://image.tmdb.org/t/p/w500/specials.jpg",
                1 to "https://image.tmdb.org/t/p/w500/one.jpg"
            ),
            posters
        )
        assertEquals(emptyMap<Int, String>(), tmdbSeasonPosters(null))
    }

    @Test
    fun `season posters land on the title without touching the episodes`() {
        val meta = meta(listOf(episode(1, 1), episode(2, 1)), seasonPosters = mapOf(1 to "addon-1", 3 to "addon-3"))

        val result = withTmdbSeasonPosters(meta, mapOf(1 to "tmdb-1", 2 to "tmdb-2"))

        assertEquals(mapOf(1 to "tmdb-1", 2 to "tmdb-2", 3 to "addon-3"), result.seasonPosters)
        assertSame(meta.videos, result.videos)
    }

    @Test
    fun `a poster the add-on put on an episode gives way to the season's own`() {
        val meta = meta(listOf(episode(1, 1, seasonPoster = "addon-1"), episode(2, 1, seasonPoster = "addon-2")))

        val result = withTmdbSeasonPosters(meta, mapOf(1 to "tmdb-1"))

        assertEquals(listOf("tmdb-1", "addon-2"), result.videos.map { it.seasonPoster })
    }

    @Test
    fun `no posters leaves the title as it is`() {
        val meta = meta(listOf(episode(1, 1)))

        assertSame(meta, withTmdbSeasonPosters(meta, emptyMap()))
    }

    private fun episode(season: Int, number: Int, seasonPoster: String? = null) = Video(
        id = "s${season}e$number",
        title = "Episode $number",
        released = null,
        thumbnail = null,
        season = season,
        episode = number,
        overview = null,
        seasonPoster = seasonPoster
    )

    private fun meta(videos: List<Video>, seasonPosters: Map<Int, String> = emptyMap()) = Meta(
        id = "tt1",
        type = ContentType.SERIES,
        name = "Show",
        poster = null,
        posterShape = PosterShape.POSTER,
        background = null,
        logo = null,
        description = null,
        releaseInfo = null,
        imdbRating = null,
        genres = emptyList(),
        runtime = null,
        director = emptyList(),
        cast = emptyList(),
        videos = videos,
        country = null,
        awards = null,
        language = null,
        links = emptyList(),
        seasonPosters = seasonPosters
    )
}
