package com.nuvio.tv.data.repository

import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.WatchProgress
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class TraktTrackingProgressProviderTest {

    private val mapping = mockk<TraktEpisodeMappingService>()
    private val provider = TraktTrackingProgressProvider(
        syncRepository = mockk(relaxed = true),
        historyService = mockk(relaxed = true),
        episodeMappingService = mapping,
        layoutPreferences = mockk(relaxed = true),
        profileManager = mockk<ProfileManager> { every { activeProfileId } returns MutableStateFlow(1) },
        settingsDataStore = mockk(relaxed = true),
        authDataStore = mockk(relaxed = true)
    )

    private val seed = WatchProgress(
        contentId = "tt0903747",
        contentType = "series",
        name = "Show",
        poster = null,
        backdrop = null,
        logo = null,
        videoId = "tt0903747:2:3",
        season = 2,
        episode = 3,
        episodeTitle = null,
        position = 1L,
        duration = 1L,
        lastWatched = 1L
    )

    @Test
    fun `an episode number that could not be looked up is not asked for again straight away`() = runBlocking {
        coEvery { mapping.resolveAddonEpisode(any(), any(), any(), any(), any()) } returns AddonEpisodeResolution.Unavailable

        repeat(3) { assertEquals(seed, provider.prepareNextUpSeed(seed)) }

        coVerify(exactly = 1) { mapping.resolveAddonEpisode(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `a failed lookup is not asked for again straight away either`() = runBlocking {
        coEvery { mapping.resolveAddonEpisode(any(), any(), any(), any(), any()) } throws IllegalStateException("offline")

        repeat(3) { provider.prepareNextUpSeed(seed) }

        coVerify(exactly = 1) { mapping.resolveAddonEpisode(any(), any(), any(), any(), any()) }
    }
}
