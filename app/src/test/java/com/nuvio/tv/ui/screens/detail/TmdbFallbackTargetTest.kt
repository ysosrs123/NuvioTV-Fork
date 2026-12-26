package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.core.tmdb.TmdbEpisodeEnrichment
import com.nuvio.tv.core.tmdb.TmdbIdStore
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.core.tmdb.tmdbSeasonNumbers
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbFindResponse
import com.nuvio.tv.data.remote.api.TmdbFindResult
import com.nuvio.tv.data.remote.api.TmdbSeasonSummary
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import retrofit2.Response

class TmdbFallbackTargetTest {

    private val api = mockk<TmdbApi>()
    private val tmdb = TmdbService(api, mockk<TmdbIdStore>(relaxed = true))

    private fun answer(response: TmdbFindResponse) {
        coEvery { api.findByExternalId(any(), any(), any(), any()) } returns Response.success(response)
    }

    @Test
    fun `a film listed as a series opens as a film`() = runBlocking<Unit> {
        answer(TmdbFindResponse(movieResults = listOf(TmdbFindResult(id = 1620040))))

        assertEquals(
            TmdbFallbackTarget(1620040, "movie"),
            tmdbFallbackTarget("tt39368485", "series", hasAddons = true, tmdb = tmdb)
        )
    }

    @Test
    fun `a film listed as a film opens as a film`() = runBlocking<Unit> {
        answer(TmdbFindResponse(movieResults = listOf(TmdbFindResult(id = 1620040))))

        assertEquals(
            TmdbFallbackTarget(1620040, "movie"),
            tmdbFallbackTarget("tt39368485", "movie", hasAddons = true, tmdb = tmdb)
        )
    }

    @Test
    fun `a series opens as a series`() = runBlocking<Unit> {
        answer(TmdbFindResponse(tvResults = listOf(TmdbFindResult(id = 42))))

        assertEquals(
            TmdbFallbackTarget(42, "series"),
            tmdbFallbackTarget("tt100", "series", hasAddons = true, tmdb = tmdb)
        )
    }

    @Test
    fun `a series is not looked up for a film`() = runBlocking<Unit> {
        answer(TmdbFindResponse(tvResults = listOf(TmdbFindResult(id = 42))))

        assertNull(tmdbFallbackTarget("tt100", "movie", hasAddons = true, tmdb = tmdb))
    }

    @Test
    fun `episodes get the ids add-ons use, in order, with TMDB's text`() {
        val episodes = tmdbFallbackEpisodes(
            "tt37196475",
            mapOf(
                (2 to 1) to episode("Back again"),
                (1 to 2) to episode(null),
                (1 to 1) to episode("Pilot", airDate = "2025-12-07", runtime = 40)
            ),
            "Episode"
        )

        assertEquals(listOf("tt37196475:1:1", "tt37196475:1:2", "tt37196475:2:1"), episodes.map { it.id })
        assertEquals(listOf("Pilot", "Episode 2", "Back again"), episodes.map { it.title })
        assertEquals(listOf(1 to 1, 1 to 2, 2 to 1), episodes.map { it.season to it.episode })
        assertEquals("2025-12-07", episodes.first().released)
        assertEquals(40, episodes.first().runtime)
    }

    @Test
    fun `without an IMDb id the episodes stay under the TMDB one`() {
        assertEquals("tmdb:7:1:1", tmdbFallbackEpisodes("tmdb:7", mapOf((1 to 1) to episode("One")), "Episode").single().id)
    }

    @Test
    fun `every season with episodes is asked for, with or without a poster`() {
        val seasons = listOf(
            TmdbSeasonSummary(seasonNumber = 2, episodeCount = 8),
            TmdbSeasonSummary(seasonNumber = 0, episodeCount = 3),
            TmdbSeasonSummary(seasonNumber = 1, posterPath = "/one.jpg"),
            TmdbSeasonSummary(seasonNumber = 3, episodeCount = 0),
            TmdbSeasonSummary()
        )

        assertEquals(listOf(0, 1, 2), tmdbSeasonNumbers(seasons))
        assertEquals(emptyList<Int>(), tmdbSeasonNumbers(null))
    }

    private fun episode(title: String?, airDate: String? = null, runtime: Int? = null) =
        TmdbEpisodeEnrichment(title = title, overview = null, thumbnail = null, airDate = airDate, runtimeMinutes = runtime)

    @Test
    fun `nothing is looked up before the add-ons have loaded or for other ids`() = runBlocking<Unit> {
        assertNull(tmdbFallbackTarget("tt39368485", "movie", hasAddons = false, tmdb = tmdb))
        assertNull(tmdbFallbackTarget("kitsu:12", "anime", hasAddons = true, tmdb = tmdb))
        assertNull(tmdbFallbackTarget("tt100:1:2", "series", hasAddons = true, tmdb = tmdb))

        coVerify(exactly = 0) { api.findByExternalId(any(), any(), any(), any()) }
    }

    @Test
    fun `a TMDB id keeps the type it was opened with`() = runBlocking<Unit> {
        assertEquals(
            TmdbFallbackTarget(7, "series"),
            tmdbFallbackTarget("tmdb:7", "series", hasAddons = false, tmdb = tmdb)
        )
    }
}
