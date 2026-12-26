package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.core.tmdb.TmdbEnrichment
import com.nuvio.tv.core.tmdb.TmdbMetadataService
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.WatchProgress
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinueWatchingFilmFallbackTest {

    private val tmdb = mockk<TmdbService>()
    private val metadata = mockk<TmdbMetadataService>()

    private fun progress(
        type: String = "movie",
        name: String = "",
        poster: String? = null,
        backdrop: String? = null
    ) = WatchProgress(
        contentId = "tt100", contentType = type, name = name, poster = poster, backdrop = backdrop, logo = null,
        videoId = "tt100", season = null, episode = null, episodeTitle = null,
        position = 10L, duration = 100L, lastWatched = 1L
    )

    private fun film(title: String?, original: String? = null) = TmdbEnrichment(
        localizedTitle = title, description = "About", genres = listOf("Drama"), backdrop = "b", logo = "l", poster = "p",
        directorMembers = emptyList(), writerMembers = emptyList(), castMembers = emptyList(), releaseInfo = "2026",
        rating = 7.5, runtimeMinutes = 90, director = emptyList(), writer = emptyList(),
        productionCompanies = emptyList(), networks = emptyList(), ageRating = "M", status = "Released",
        countries = listOf("AU"), language = "en", collectionId = null, collectionName = null, originalTitle = original
    )

    private suspend fun details(progress: WatchProgress, hasAddons: Boolean = true) =
        filmDetailsFromTmdb(progress, hasAddons, "en", tmdb, metadata)

    @Test
    fun `an empty film card is filled from TMDB`() = runBlocking {
        coEvery { tmdb.imdbToTmdb("tt100", "movie") } returns 7
        coEvery { metadata.fetchEnrichment("7", ContentType.MOVIE, "en", any()) } returns film("Scales")

        val summary = details(progress())!!

        assertEquals("tt100", summary.id)
        assertEquals("Scales", summary.name)
        assertEquals("p", summary.poster)
        assertEquals("b", summary.backdropUrl)
        assertEquals("2026", summary.releaseInfo)
        assertNull("TMDB's score is not an IMDb rating", summary.imdbRating)
    }

    @Test
    fun `a card with its name and a picture asks nothing`() = runBlocking {
        assertNull(details(progress(name = "Scales", backdrop = "b")))
        coVerify(exactly = 0) { tmdb.imdbToTmdb(any(), any()) }
    }

    @Test
    fun `a series is left alone`() = runBlocking {
        assertNull(details(progress(type = "series")))
        coVerify(exactly = 0) { tmdb.imdbToTmdb(any(), any()) }
    }

    @Test
    fun `nothing is asked before the add-ons are there`() = runBlocking {
        assertNull(details(progress(), hasAddons = false))
        coVerify(exactly = 0) { tmdb.imdbToTmdb(any(), any()) }
    }

    @Test
    fun `a film TMDB does not know stays as it is`() = runBlocking {
        coEvery { tmdb.imdbToTmdb("tt100", "movie") } returns null
        assertNull(details(progress()))
    }

    @Test
    fun `the original title stands in, no title is no answer`() {
        assertEquals("Vaga", film(" ", "Vaga").toFilmSummary("tt100")?.name)
        assertNull(film(null).toFilmSummary("tt100"))
    }

    @Test
    fun `a missing name or a missing picture needs details`() {
        assertTrue(needsFilmDetails(progress(name = "Scales")))
        assertTrue(needsFilmDetails(progress(poster = "p")))
        assertFalse(needsFilmDetails(progress(name = "Scales", poster = "p")))
    }
}
