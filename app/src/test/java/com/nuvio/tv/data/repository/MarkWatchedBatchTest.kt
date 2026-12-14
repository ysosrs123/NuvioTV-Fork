package com.nuvio.tv.data.repository

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.tracking.TrackingHistoryWriterRegistry
import com.nuvio.tv.core.tracking.TrackingProgressProvider
import com.nuvio.tv.core.tracking.TrackingProgressProviderRegistry
import com.nuvio.tv.core.tracking.TrackingProviderId
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.data.local.WatchProgressPreferences
import com.nuvio.tv.data.local.WatchProgressSource
import com.nuvio.tv.data.local.WatchedItemsPreferences
import com.nuvio.tv.domain.model.WatchProgress
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkWatchedBatchTest {

    @Test
    fun `marking a long show watched gives the provider one batch`() = runBlocking {
        val provider = trackingProvider()
        val repository = repository(provider)
        assertTrue(
            "the provider never became the source",
            withTimeoutOrNull(5_000) { repository.observeWatchedMovieIds().first { SENTINEL in it } } != null
        )
        val batch = slot<List<WatchProgress>>()
        every { provider.applyOptimisticProgressBatch(capture(batch), false) } returns Unit

        repository.markAsCompletedBatch(episodes(5_000).map { it.copy(position = 10L, progressPercent = null) })

        verify(exactly = 1) { provider.applyOptimisticProgressBatch(any(), false) }
        verify(exactly = 0) { provider.applyOptimisticProgress(any(), any()) }
        assertEquals(5_000, batch.captured.size)
        assertTrue(batch.captured.all { it.progressPercent == 100f && it.position == it.duration })
    }

    @Test
    fun `unmarking many episodes gives each provider one batch`() = runBlocking {
        val provider = trackingProvider()
        val repository = repository(provider)

        repository.removeFromHistoryBatch(SHOW, null, (1..500).map { Triple(1, it, null) })

        verify(exactly = 1) { provider.applyOptimisticRemovalBatch(SHOW, (1..500).map { 1 to it }) }
        verify(exactly = 0) { provider.applyOptimisticRemoval(any(), any(), any()) }
    }

    private fun trackingProvider() = mockk<TrackingProgressProvider>(relaxed = true) {
        every { providerId } returns TrackingProviderId.TRAKT
        every { isAuthenticated } returns MutableStateFlow(true)
        every { watchedMovieIds } returns MutableStateFlow(setOf(SENTINEL))
        every { reportedWatchedMovieIds } returns MutableStateFlow(setOf(SENTINEL))
    }

    private fun repository(provider: TrackingProgressProvider): WatchProgressRepositoryImpl {
        val profileManager = mockk<ProfileManager>(relaxed = true) {
            every { activeProfileId } returns MutableStateFlow(1)
        }
        val progressPreferences = mockk<WatchProgressPreferences>(relaxed = true) {
            coEvery { getAllRawEntries(any()) } returns emptyMap()
            every { allProgress } returns flowOf(emptyList())
        }
        val traktSettings = mockk<TraktSettingsDataStore>(relaxed = true) {
            every { watchProgressSource } returns MutableStateFlow(WatchProgressSource.TRAKT)
        }
        return WatchProgressRepositoryImpl(
            watchProgressPreferences = progressPreferences,
            traktSettingsDataStore = traktSettings,
            layoutPreferenceDataStore = mockk(relaxed = true),
            watchProgressSyncService = mockk(relaxed = true),
            watchedItemsPreferences = mockk<WatchedItemsPreferences>(relaxed = true) {
                every { pendingProviderMarks } returns flowOf(emptySet())
            },
            watchedItemsSyncService = mockk(relaxed = true),
            authManager = mockk<AuthManager>(relaxed = true) { every { isAuthenticated } returns false },
            metaRepository = mockk(relaxed = true),
            tmdbService = mockk(relaxed = true),
            profileManager = profileManager,
            trackingProgressProviders = TrackingProgressProviderRegistry(setOf(provider)),
            trackingHistoryWriters = TrackingHistoryWriterRegistry(emptySet()),
            mutationStore = mockk(relaxed = true),
            serverWatched = mockk(relaxed = true),
            addonEventDispatcher = mockk(relaxed = true)
        )
    }

    private fun episodes(count: Int): List<WatchProgress> = (1..count).map { index ->
        val season = (index - 1) / 250 + 1
        val episode = (index - 1) % 250 + 1
        WatchProgress(
            contentId = SHOW,
            contentType = "series",
            name = "Long show",
            poster = null,
            backdrop = null,
            logo = null,
            videoId = "$SHOW:$season:$episode",
            season = season,
            episode = episode,
            episodeTitle = null,
            position = 1_000L,
            duration = 1_000L,
            lastWatched = 100L,
            progressPercent = 100f
        )
    }

    private companion object {
        const val SHOW = "tt0055665"
        const val SENTINEL = "tt9999999"
    }
}
