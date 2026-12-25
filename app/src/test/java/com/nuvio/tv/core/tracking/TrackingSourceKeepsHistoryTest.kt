package com.nuvio.tv.core.tracking

import com.nuvio.tv.TestPreferencesStore
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.WatchedItemsRemoteSyncResult
import com.nuvio.tv.core.sync.WatchedItemsSyncService
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.data.local.WatchProgressSource
import com.nuvio.tv.data.local.WatchedItemsPreferences
import com.nuvio.tv.data.repository.shouldRetainTraktLocalProgress
import com.nuvio.tv.domain.model.LibrarySourceMode
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class TrackingSourceKeepsHistoryTest {

    private val trackers = WatchProgressSource.entries.filter { it.providerId != null }

    @Test
    fun `choosing a tracker hides the marks and going back shows them again, without an account`() = runTest {
        for (tracker in trackers) {
            val box = Box(WatchProgressSource.NUVIO_SYNC)
            box.mark("tt1", "tt2")

            box.controller.selectWatchProgressSource(tracker)
            assertEquals("$tracker", emptySet<String>(), box.marks())

            box.controller.selectWatchProgressSource(WatchProgressSource.NUVIO_SYNC)
            assertEquals("$tracker", setOf("tt1", "tt2"), box.marks())
        }
    }

    @Test
    fun `a first sign-in keeps what was watched before it`() = runTest {
        for (tracker in trackers) {
            // The default source, before anybody signed in.
            val box = Box(tracker)
            box.mark("tt1")

            box.controller.reconcileConnectedProviders(emptySet())
            assertEquals("$tracker", setOf("tt1"), box.marks())
            box.controller.reconcileConnectedProviders(setOf(tracker.providerId!!))
            assertEquals(tracker, box.source)
            assertEquals("$tracker", emptySet<String>(), box.marks())

            box.controller.selectWatchProgressSource(WatchProgressSource.NUVIO_SYNC)
            assertEquals("$tracker", setOf("tt1"), box.marks())
        }
    }

    @Test
    fun `a sign-in after a sign-out keeps what was watched in between`() = runTest {
        for (tracker in trackers) {
            val box = Box(WatchProgressSource.NUVIO_SYNC)
            box.mark("tt1")
            box.controller.selectWatchProgressSource(tracker)
            box.mark("tt2")

            box.controller.reconcileConnectedProviders(emptySet())
            box.mark("tt3")
            assertEquals("$tracker", setOf("tt1", "tt2", "tt3"), box.marks())
            box.controller.reconcileConnectedProviders(setOf(tracker.providerId!!))
            assertEquals(tracker, box.source)
            assertEquals("$tracker", emptySet<String>(), box.marks())

            box.controller.reconcileConnectedProviders(emptySet())
            assertEquals("$tracker", setOf("tt1", "tt2", "tt3"), box.marks())
        }
    }

    @Test
    fun `with an account its list decides after going back`() = runTest {
        for (tracker in trackers) {
            val box = Box(WatchProgressSource.NUVIO_SYNC, account = listOf(item("tt1"), item("tt9")))
            box.mark("tt1", "tt2")

            box.controller.selectWatchProgressSource(tracker)
            box.controller.selectWatchProgressSource(WatchProgressSource.NUVIO_SYNC)

            assertEquals("$tracker", setOf("tt1", "tt9"), box.marks())
        }
    }

    @Test
    fun `places kept on the box do not show while Trakt is the source`() {
        val shown = mergeProgressProjectionWithRetainedLocal(
            providerEntries = listOf(place("tt1", position = 50)),
            localEntries = listOf(place("tt1", position = 10), place("tt2", position = 20), place("yt_id:abc", position = 30)),
            retainsLocalProgress = ::shouldRetainTraktLocalProgress
        )

        assertEquals(setOf("tt1" to 50L, "yt_id:abc" to 30L), shown.map { it.contentId to it.position }.toSet())
        assertEquals(2, shown.size)
    }

    /** [account] is what the Nuvio account holds, or null without one. */
    private inner class Box(var source: WatchProgressSource, account: List<WatchedItem>? = null) {
        private var remembered: WatchProgressSource? = null
        private val store = TestPreferencesStore()
        private val profiles = mockk<ProfileManager> { every { activeProfileId } returns MutableStateFlow(1) }
        private val watched = WatchedItemsPreferences(
            mockk<ProfileDataStoreFactory> { every { get(any(), any()) } returns store },
            profiles
        )
        private val settings = mockk<TraktSettingsDataStore>(relaxed = true).also {
            coEvery { it.getWatchProgressSource(1) } answers { source }
            coEvery { it.setWatchProgressSource(any(), 1) } answers { source = firstArg() }
            coEvery { it.getRememberedWatchProgressSource(1) } answers { remembered }
            coEvery { it.setRememberedWatchProgressSource(any(), 1) } answers { remembered = firstArg() }
            coEvery { it.getLibrarySourceMode(1) } returns LibrarySourceMode.LOCAL
            coEvery { it.getRememberedLibrarySourceMode(1) } returns null
        }
        private val sync = mockk<WatchedItemsSyncService>().also {
            coEvery { it.syncSnapshotFromRemoteUnlessCurrent(1) } coAnswers {
                if (account == null) {
                    Result.failure(IllegalStateException("signed out"))
                } else {
                    watched.replaceWithRemoteItems(account, lastSuccessfulPushMs = 100L, profileId = 1)
                    Result.success(mockk<WatchedItemsRemoteSyncResult>())
                }
            }
        }
        val controller = TrackingSourceController(
            settings,
            TrackingProgressProviderRegistry(
                trackers.map { tracker ->
                    mockk<TrackingProgressProvider>(relaxed = true) { every { providerId } returns tracker.providerId!! }
                }.toSet()
            ),
            TrackingLibraryProviderRegistry(emptySet()),
            mockk(relaxed = true), watched, sync, mockk(relaxed = true), mockk(relaxed = true), profiles
        )

        suspend fun mark(vararg ids: String) = ids.forEach { watched.markAsWatched(item(it), profileId = 1) }
        suspend fun marks(): Set<String> = watched.getAllItems(1).map { it.contentId }.toSet()
    }

    private fun item(id: String) = WatchedItem(contentId = id, contentType = "movie", title = id, watchedAt = 10L)

    private fun place(id: String, position: Long) = WatchProgress(
        contentId = id, contentType = "movie", name = id, poster = null, backdrop = null, logo = null, videoId = id,
        season = null, episode = null, episodeTitle = null, position = position, duration = 100L, lastWatched = position
    )
}
