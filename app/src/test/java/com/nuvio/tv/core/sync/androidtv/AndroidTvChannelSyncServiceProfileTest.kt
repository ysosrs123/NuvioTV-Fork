package com.nuvio.tv.core.sync.androidtv

import com.nuvio.tv.cachedInProgress
import com.nuvio.tv.cachedNextUp
import com.nuvio.tv.data.local.ContinueWatchingEnrichmentCache
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.profileManagerMock
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class AndroidTvChannelSyncServiceProfileTest {

    @Test
    fun `a cold reconcile shows one resolved profile's rows, read with its settings`() = runBlocking {
        // Boot runs before profile 3 resolves (profile 1's cap/dismissal would hide profile 3's rows),
        // then switches to profile 2 between the two snapshot reads.
        val activeProfile = MutableStateFlow(1)
        val ready = MutableStateFlow(false)
        val all = TraktSettingsDataStore.CONTINUE_WATCHING_DAYS_CAP_ALL
        val inProgress = (1..3).associateWith { listOf(cachedInProgress("tt_p${it}_movie", backdrop = "backdrop", lastWatched = 2_000L, episodeThumbnail = "thumbnail")) }
        val nextUp = (1..3).associateWith { listOf(cachedNextUp("tt_p${it}_show")) }
        val cache = mockk<ContinueWatchingEnrichmentCache> {
            coEvery { getInProgressSnapshot() } coAnswers { inProgress.getValue(activeProfile.value).also { activeProfile.value = 2 } }
            coEvery { getInProgressSnapshot(any()) } coAnswers { inProgress.getValue(firstArg()).also { activeProfile.value = 2 } }
            coEvery { getNextUpSnapshot() } coAnswers { nextUp.getValue(activeProfile.value) }
            coEvery { getNextUpSnapshot(any()) } coAnswers { nextUp.getValue(firstArg()) }
        }
        val manager = mockk<AndroidTvChannelManager>(relaxed = true) {
            every { isSupported() } returns true
        }
        val service = AndroidTvChannelSyncService(
            mockk(relaxed = true), manager, cache,
            mockk<LayoutPreferenceDataStore> {
                every { customPosterUrlPattern } returns flowOf("")
                every { customPosterEnabledScreens } returns flowOf(emptySet())
                every { useEpisodeThumbnailsInCw } returns activeProfile.map { it == 1 }
            },
            mockk<TraktSettingsDataStore> {
                every { continueWatchingDaysCap } returns activeProfile.map { if (it == 1) 1 else all }
                every { dismissedNextUpKeys } returns activeProfile.map { if (it == 1) setOf("tt_p3_show") else emptySet() }
            },
            mockk(relaxed = true),
            mockk(relaxed = true),
            profileManagerMock(activeProfile, ready),
            mockk<com.nuvio.tv.core.recommendations.TvHomeRowVisibility> { coEvery { isShown(any()) } returns true }
        )

        val reconcile = launch(start = CoroutineStart.UNDISPATCHED) { service.reconcileFromCache() }
        activeProfile.value = 3
        ready.value = true
        reconcile.join()

        val reconciled = slot<List<WatchProgress>>()
        coVerify(exactly = 1) { manager.reconcile(capture(reconciled), any()) }
        assertEquals(setOf("tt_p3_movie", "tt_p3_show"), reconciled.captured.map { it.contentId }.toSet())
        assertEquals("backdrop", reconciled.captured.single { it.contentId == "tt_p3_movie" }.backdrop)

        activeProfile.value = 1; ready.value = false
        val withSettings = launch(start = CoroutineStart.UNDISPATCHED) {
            service.reconcileFromCache(ChannelSettingsSnapshot(all, emptySet(), useEpisodeThumbnails = false))
        }
        activeProfile.value = 3; ready.value = true
        withSettings.join()
        val reconciledAgain = mutableListOf<List<WatchProgress>>()
        coVerify(exactly = 2) { manager.reconcile(capture(reconciledAgain), any()) }
        coVerify(exactly = 0) { cache.getInProgressSnapshot() }
        assertEquals(setOf("tt_p3_movie", "tt_p3_show"), reconciledAgain.last().map { it.contentId }.toSet())
    }

    @Test
    fun `a reconcile waiting for the profile does not hold the sync lock`() = runBlocking {
        val ready = MutableStateFlow(false)
        val manager = mockk<AndroidTvChannelManager>(relaxed = true) {
            every { isSupported() } returns true
        }
        val service = AndroidTvChannelSyncService(
            mockk(relaxed = true), manager, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), profileManagerMock(MutableStateFlow(1), ready),
            mockk<com.nuvio.tv.core.recommendations.TvHomeRowVisibility> { coEvery { isShown(any()) } returns true }
        )

        val reconcile = launch(start = CoroutineStart.UNDISPATCHED) { service.reconcileFromCache() }
        val lock = AndroidTvChannelSyncService::class.java.getDeclaredField("reconcileMutex")
            .apply { isAccessible = true }
            .get(service) as Mutex

        assertFalse(lock.isLocked)
        reconcile.cancel()
    }

    @Test
    fun `a profile nobody picked shows nothing on the launcher`() = runBlocking {
        val manager = mockk<AndroidTvChannelManager>(relaxed = true) {
            every { isSupported() } returns true
        }
        val profiles = profileManagerMock(MutableStateFlow(1), MutableStateFlow(true))
        coEvery { profiles.savedActiveProfileUnpicked() } returns true
        val cache = mockk<ContinueWatchingEnrichmentCache>()
        val service = AndroidTvChannelSyncService(
            mockk(relaxed = true), manager, cache, mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), profiles,
            mockk<com.nuvio.tv.core.recommendations.TvHomeRowVisibility> { coEvery { isShown(any()) } returns true }
        )

        service.reconcileFromCache()

        coVerify(exactly = 1) { manager.reconcile(emptyList(), any()) }
        coVerify(exactly = 0) { cache.getInProgressSnapshot(any()) }
    }
}
