package com.nuvio.tv.core.tracking

import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.data.local.WatchProgressSource
import com.nuvio.tv.data.local.WatchedItemsPreferences
import com.nuvio.tv.domain.model.LibrarySourceMode
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test

class TrackingSourcePendingMarksTest {

    @Test
    fun `switching to a provider keeps the marks still waiting for a provider`() = runTest {
        val settings = mockk<TraktSettingsDataStore>(relaxed = true)
        coEvery { settings.getWatchProgressSource(1) } returns WatchProgressSource.NUVIO_SYNC
        val provider = mockk<TrackingProgressProvider>(relaxed = true)
        every { provider.providerId } returns TrackingProviderId.TRAKT
        val watchedItems = mockk<WatchedItemsPreferences>(relaxed = true)
        val controller = TrackingSourceController(
            settings, TrackingProgressProviderRegistry(setOf(provider)), TrackingLibraryProviderRegistry(emptySet()),
            mockk(relaxed = true), watchedItems, mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true),
            mockk<ProfileManager> { every { activeProfileId } returns MutableStateFlow(1) }
        )

        controller.selectWatchProgressSource(WatchProgressSource.TRAKT)

        coVerify(exactly = 1) { watchedItems.setAsideKeepingPendingProviderMarks(1) }
        coVerify(exactly = 0) { watchedItems.clearAll(any()) }
        coVerify(exactly = 0) { watchedItems.restoreSetAside(any()) }
    }

    @Test
    fun `going back to Nuvio Sync brings the marks back before the choice is stored`() = runTest {
        val settings = mockk<TraktSettingsDataStore>(relaxed = true)
        coEvery { settings.getWatchProgressSource(1) } returns WatchProgressSource.TRAKT
        val watchedItems = mockk<WatchedItemsPreferences>(relaxed = true)

        controller(settings, watchedItems).selectWatchProgressSource(WatchProgressSource.NUVIO_SYNC)

        coVerifyOrder {
            watchedItems.restoreSetAside(1)
            settings.setWatchProgressSource(WatchProgressSource.NUVIO_SYNC, 1)
        }
    }

    @Test
    fun `a lost sign-in brings the marks back too`() = runTest {
        val settings = mockk<TraktSettingsDataStore>(relaxed = true)
        coEvery { settings.getWatchProgressSource(1) } returns WatchProgressSource.TRAKT
        coEvery { settings.getLibrarySourceMode(1) } returns LibrarySourceMode.LOCAL
        coEvery { settings.getRememberedWatchProgressSource(1) } returns null
        coEvery { settings.getRememberedLibrarySourceMode(1) } returns null
        val watchedItems = mockk<WatchedItemsPreferences>(relaxed = true)

        controller(settings, watchedItems).reconcileConnectedProviders(emptySet())

        coVerify(exactly = 1) { watchedItems.restoreSetAside(1) }
    }

    private fun controller(settings: TraktSettingsDataStore, watchedItems: WatchedItemsPreferences) =
        TrackingSourceController(
            settings, TrackingProgressProviderRegistry(emptySet()), TrackingLibraryProviderRegistry(emptySet()),
            mockk(relaxed = true), watchedItems, mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true),
            mockk<ProfileManager> { every { activeProfileId } returns MutableStateFlow(1) }
        )
}
