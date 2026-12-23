package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.core.tmdb.TmdbIdStore
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbFindResponse
import com.nuvio.tv.data.remote.api.TmdbFindResult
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
    fun `a series keeps the error, its page would have no episodes`() = runBlocking<Unit> {
        answer(TmdbFindResponse(tvResults = listOf(TmdbFindResult(id = 42))))

        assertNull(tmdbFallbackTarget("tt100", "series", hasAddons = true, tmdb = tmdb))
    }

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
