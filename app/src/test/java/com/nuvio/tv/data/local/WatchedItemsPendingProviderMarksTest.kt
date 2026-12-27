package com.nuvio.tv.data.local

import com.nuvio.tv.TestPreferencesStore
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.WatchedItem
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Single items marked watched while a tracking provider is the watch progress source are kept as
 * pending marks until the provider reports them, since it may never know them.
 */
class WatchedItemsPendingProviderMarksTest {

    @Test
    fun `a mark made with a provider as the source stays pending until it is unmarked`() = runTest {
        val preferences = harness()

        preferences.markAsWatched(item(VIDEO), profileId = 1, pendingProviderMark = true)
        assertEquals(setOf(VIDEO), preferences.observePendingProviderMarks(1).first())

        preferences.unmarkAsWatched(VIDEO, profileId = 1)
        assertEquals(emptySet<String>(), preferences.observePendingProviderMarks(1).first())
        assertEquals(emptyList<WatchedItem>(), preferences.getAllItems(1))
    }

    @Test
    fun `episodes and marks made without a provider are never pending`() = runTest {
        val preferences = harness()

        preferences.markAsWatched(item("tt_show", season = 1, episode = 2), profileId = 1, pendingProviderMark = true)
        preferences.markAsWatched(item("tt_movie"), profileId = 1)

        assertEquals(emptySet<String>(), preferences.observePendingProviderMarks(1).first())
    }

    @Test
    fun `an acknowledged mark stops being pending and stays marked`() = runTest {
        val preferences = harness()
        preferences.markAsWatched(item(MOVIE), profileId = 1, pendingProviderMark = true)

        preferences.acknowledgePendingProviderMarks(setOf(MOVIE), profileId = 1)

        assertEquals(emptySet<String>(), preferences.observePendingProviderMarks(1).first())
        assertEquals(listOf(MOVIE), preferences.getAllItems(1).map { it.contentId })
    }

    @Test
    fun `a source switch keeps pending marks and hides everything else`() = runTest {
        val preferences = harness()
        preferences.markAsWatched(item(VIDEO), profileId = 1, pendingProviderMark = true)
        preferences.markAsWatched(item(MOVIE), profileId = 1)
        preferences.markAsWatched(item("tt_show", season = 1, episode = 2), profileId = 1)

        preferences.setAsideKeepingPendingProviderMarks(profileId = 1)

        assertEquals(listOf(VIDEO), preferences.getAllItems(1).map { it.contentId })
        assertEquals(setOf(VIDEO), preferences.observePendingProviderMarks(1).first())
    }

    @Test
    fun `what a source switch hid comes back`() = runTest {
        val preferences = harness()
        preferences.markAsWatched(item(MOVIE), profileId = 1)
        preferences.markAsWatched(item("tt_show", season = 1, episode = 2), profileId = 1)

        preferences.setAsideKeepingPendingProviderMarks(profileId = 1)
        assertEquals(emptyList<WatchedItem>(), preferences.getAllItems(1))
        preferences.markAsWatched(item(MOVIE, watchedAt = 99L), profileId = 1)
        // From one provider to the next: nothing set aside earlier is lost.
        preferences.setAsideKeepingPendingProviderMarks(profileId = 1)
        preferences.markAsWatched(item("tt_show", season = 1, episode = 3), profileId = 1)
        preferences.restoreSetAside(profileId = 1)

        assertEquals(
            setOf(MOVIE to 99L, "tt_show" to 10L),
            preferences.getAllItems(1).map { it.contentId to it.watchedAt }.toSet()
        )
        assertEquals(setOf(null, 2, 3), preferences.getAllItems(1).map { it.episode }.toSet())
        assertEquals(3, preferences.getAllItems(1).size)
    }

    @Test
    fun `episodes a provider lacks are hidden, not lost`() = runTest {
        val preferences = harness()
        for (episode in 1..3) preferences.markAsWatched(item("tt_show", season = 1, episode = episode), profileId = 1)
        preferences.setAsideKeepingPendingProviderMarks(profileId = 1)
        preferences.markAsWatched(item("tt_show", season = 1, episode = 2, watchedAt = 20L), profileId = 1)

        preferences.setAsideEpisodes("tt_show", listOf(1 to 2, 1 to 9), profileId = 1)
        assertEquals(emptyList<WatchedItem>(), preferences.getAllItems(1))

        preferences.restoreSetAside(profileId = 1)
        assertEquals(
            mapOf(1 to 10L, 2 to 20L, 3 to 10L),
            preferences.getAllItems(1).associate { it.episode to it.watchedAt }
        )
    }

    @Test
    fun `a mark taken off while a provider is the source does not come back`() = runTest {
        val preferences = harness()
        preferences.markAsWatched(item(MOVIE), profileId = 1)
        listOf(1, 2, 3).forEach { preferences.markAsWatched(item("tt_show", season = 1, episode = it), profileId = 1) }
        preferences.setAsideKeepingPendingProviderMarks(profileId = 1)

        preferences.unmarkAsWatched(MOVIE, profileId = 1)
        preferences.unmarkAsWatchedBatch("tt_show", listOf(1 to 1, 1 to 2), profileId = 1)
        preferences.restoreSetAside(profileId = 1)

        assertEquals(listOf(3), preferences.getAllItems(1).map { it.episode })
    }

    @Test
    fun `a pending mark whose item is gone is not reported`() = runTest {
        val preferences = harness()
        preferences.markAsWatched(item(VIDEO, watchedAt = 50L), profileId = 1, pendingProviderMark = true)

        // A Nuvio sync snapshot that no longer has it, taken after it was pushed.
        preferences.replaceWithRemoteItems(remoteItems = emptyList(), lastSuccessfulPushMs = 100L, profileId = 1)

        assertEquals(emptySet<String>(), preferences.observePendingProviderMarks(1).first())
    }

    @Test
    fun `clearing everything also forgets pending marks`() = runTest {
        val preferences = harness()
        preferences.markAsWatched(item(VIDEO), profileId = 1, pendingProviderMark = true)

        preferences.clearAll(profileId = 1)
        preferences.markAsWatched(item(VIDEO), profileId = 1)

        assertEquals(emptySet<String>(), preferences.observePendingProviderMarks(1).first())
    }

    private fun harness(): WatchedItemsPreferences {
        val store = TestPreferencesStore()
        val factory = mockk<ProfileDataStoreFactory>()
        every { factory.get(any(), any()) } returns store
        val profileManager = mockk<ProfileManager>()
        every { profileManager.activeProfileId } returns MutableStateFlow(1)
        return WatchedItemsPreferences(factory, profileManager)
    }

    private fun item(contentId: String, season: Int? = null, episode: Int? = null, watchedAt: Long = 10L) =
        WatchedItem(
            contentId = contentId,
            contentType = if (season != null) "series" else "youtube",
            title = contentId,
            season = season,
            episode = episode,
            watchedAt = watchedAt
        )

    private companion object {
        const val VIDEO = "yt_id:abc123"
        const val MOVIE = "tt0000001"
    }
}
