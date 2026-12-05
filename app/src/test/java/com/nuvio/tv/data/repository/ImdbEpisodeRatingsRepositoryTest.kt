package com.nuvio.tv.data.repository

import com.nuvio.tv.data.remote.api.SeriesGraphApi
import com.nuvio.tv.data.remote.api.SeriesGraphEpisodeRatingDto
import com.nuvio.tv.data.remote.api.SeriesGraphSeasonRatingsDto
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.Response
import java.net.UnknownHostException

class ImdbEpisodeRatingsRepositoryTest {

    private val backup = listOf(
        SeriesGraphSeasonRatingsDto(
            episodes = listOf(SeriesGraphEpisodeRatingDto(seasonNumber = 1, episodeNumber = 1, voteAverage = 8.1))
        )
    )

    @Test
    fun `ratings come from SeriesGraph by tmdb id`() = runBlocking {
        val seriesGraph = mockk<SeriesGraphApi>()
        coEvery { seriesGraph.getSeasonRatings(11) } returns Response.success(backup)
        val repository = ImdbEpisodeRatingsRepository(seriesGraph)

        assertEquals(mapOf((1 to 1) to 8.1), repository.getEpisodeRatings("tt0000001", 11, emptyList()))
        coVerify(exactly = 1) { seriesGraph.getSeasonRatings(11) }
    }

    @Test
    fun `a second request for the same series uses the cache`() = runBlocking {
        val seriesGraph = mockk<SeriesGraphApi>()
        coEvery { seriesGraph.getSeasonRatings(any()) } returns Response.success(backup)
        val repository = ImdbEpisodeRatingsRepository(seriesGraph)

        repository.getEpisodeRatings("tt0000001", 11, emptyList())
        repository.getEpisodeRatings("tt0000001", 11, emptyList())

        coVerify(exactly = 1) { seriesGraph.getSeasonRatings(any()) }
    }

    @Test
    fun `without a tmdb id nothing is requested`() = runBlocking {
        val seriesGraph = mockk<SeriesGraphApi>()
        val repository = ImdbEpisodeRatingsRepository(seriesGraph)

        assertEquals(emptyMap<Pair<Int, Int>, Double>(), repository.getEpisodeRatings("tt0000001", null, emptyList()))
        coVerify(exactly = 0) { seriesGraph.getSeasonRatings(any()) }
    }

    @Test
    fun `a failing SeriesGraph request gives no ratings`() = runBlocking {
        val seriesGraph = mockk<SeriesGraphApi>()
        coEvery { seriesGraph.getSeasonRatings(any()) } throws UnknownHostException("seriesgraph")
        val repository = ImdbEpisodeRatingsRepository(seriesGraph)

        assertEquals(emptyMap<Pair<Int, Int>, Double>(), repository.getEpisodeRatings("tt0000001", 11, emptyList()))
    }

    @Test
    fun `a call without the tmdb id does not block a later call that has it`() = runBlocking {
        val seriesGraph = mockk<SeriesGraphApi>()
        coEvery { seriesGraph.getSeasonRatings(11) } returns Response.success(backup)
        val repository = ImdbEpisodeRatingsRepository(seriesGraph)

        repository.getEpisodeRatings("tt0000001", null, emptyList())

        assertEquals(mapOf((1 to 1) to 8.1), repository.getEpisodeRatings("tt0000001", 11, emptyList()))
    }

    @Test
    fun `an empty or failed result is not cached`() = runBlocking {
        val seriesGraph = mockk<SeriesGraphApi>()
        coEvery { seriesGraph.getSeasonRatings(11) } throws UnknownHostException("seriesgraph") andThen
            Response.success(backup)
        val repository = ImdbEpisodeRatingsRepository(seriesGraph)

        assertEquals(emptyMap<Pair<Int, Int>, Double>(), repository.getEpisodeRatings("tt0000001", 11, emptyList()))
        assertEquals(mapOf((1 to 1) to 8.1), repository.getEpisodeRatings("tt0000001", 11, emptyList()))
        coVerify(exactly = 2) { seriesGraph.getSeasonRatings(11) }
    }

    @Test
    fun `the cache follows the tmdb id, not the imdb id`() = runBlocking {
        val seriesGraph = mockk<SeriesGraphApi>()
        coEvery { seriesGraph.getSeasonRatings(any()) } returns Response.success(backup)
        val repository = ImdbEpisodeRatingsRepository(seriesGraph)

        repository.getEpisodeRatings("tt0000001", 11, emptyList())
        repository.getEpisodeRatings("tt0000001", 12, emptyList())

        coVerify(exactly = 1) { seriesGraph.getSeasonRatings(11) }
        coVerify(exactly = 1) { seriesGraph.getSeasonRatings(12) }
    }
}
