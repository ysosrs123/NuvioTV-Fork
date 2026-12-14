package com.nuvio.tv.data.repository

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.PosterShape
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.repository.MetaRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonEpisodeListServiceMissCacheTest {

    private val metaRepository = mockk<MetaRepository>()
    private var now = 1_000_000L
    private val service = AddonEpisodeListService(metaRepository).also { it.nowMs = { now } }

    private fun meta(videos: List<Video>) = Meta(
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
        links = emptyList()
    )

    private fun answer(meta: Meta) {
        every { metaRepository.getMetaFromAllAddons(any(), "tt1", any()) } returns flowOf(NetworkResult.Success(meta))
    }

    @Test
    fun `a show no addon numbers is not asked again until the retry time has passed`() = runTest {
        answer(meta(emptyList()))

        assertTrue(service.episodes("tt1", "series").isEmpty())
        verify(exactly = 2) { metaRepository.getMetaFromAllAddons(any(), "tt1", any()) }

        now += AddonEpisodeListService.MISS_RETRY_MS - 1
        assertTrue(service.episodes("tt1", "series").isEmpty())
        verify(exactly = 2) { metaRepository.getMetaFromAllAddons(any(), "tt1", any()) }

        now += 1
        service.episodes("tt1", "series")
        verify(exactly = 4) { metaRepository.getMetaFromAllAddons(any(), "tt1", any()) }
    }

    @Test
    fun `a failed or rate limited lookup is tried again after a minute`() = runTest {
        every { metaRepository.getMetaFromAllAddons(any(), "tt1", any()) } returns
            flowOf(NetworkResult.Error("HTTP 429", code = 429))

        service.episodes("tt1", "series")
        now += AddonEpisodeListService.FAILED_RETRY_MS - 1
        service.episodes("tt1", "series")
        verify(exactly = 2) { metaRepository.getMetaFromAllAddons(any(), "tt1", any()) }

        now += 1
        service.episodes("tt1", "series")
        verify(exactly = 4) { metaRepository.getMetaFromAllAddons(any(), "tt1", any()) }
    }

    @Test
    fun `every add-on saying it has no such show waits the full time`() = runTest {
        every { metaRepository.getMetaFromAllAddons(any(), "tt1", any()) } returns
            flowOf(NetworkResult.Error("not found", code = NetworkResult.META_NOT_FOUND_CODE))

        service.episodes("tt1", "series")
        now += AddonEpisodeListService.FAILED_RETRY_MS
        service.episodes("tt1", "series")
        verify(exactly = 2) { metaRepository.getMetaFromAllAddons(any(), "tt1", any()) }
    }

    @Test
    fun `episodes found after a miss are kept`() = runTest {
        answer(meta(emptyList()))
        service.episodes("tt1", "series")

        now += AddonEpisodeListService.MISS_RETRY_MS
        answer(meta(listOf(Video(id = "tt1:1:1", title = "Pilot", released = null, thumbnail = null, season = 1, episode = 1, overview = null))))

        assertEquals(1, service.episodes("tt1", "series").size)
        assertEquals(1, service.episodes("tt1", "series").size)
        verify(exactly = 3) { metaRepository.getMetaFromAllAddons(any(), "tt1", any()) }
    }
}
