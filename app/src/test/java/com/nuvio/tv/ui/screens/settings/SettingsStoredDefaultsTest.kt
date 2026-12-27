package com.nuvio.tv.ui.screens.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import com.nuvio.tv.R
import com.nuvio.tv.core.player.BufferAhead
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.torrent.TorrentSettingsData
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap

/** "Changed" and "Automatic" are measured against what an untouched box really reads from its stores. */
class SettingsStoredDefaultsTest {
    private class MemoryStore : DataStore<Preferences> {
        override val data = MutableStateFlow<Preferences>(emptyPreferences())
        private val mutex = Mutex()
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            mutex.withLock { transform(data.value).also { data.value = it } }
    }

    private val stores = ConcurrentHashMap<String, MemoryStore>()
    private val factory = mockk<ProfileDataStoreFactory> { every { get(any(), any()) } answers { stores.computeIfAbsent(secondArg()) { MemoryStore() } } }
    private val profiles = mockk<ProfileManager>(relaxed = true) { every { activeProfileId } returns MutableStateFlow(1) }
    private val player = PlayerSettingsDataStore(factory, profiles, mockk(relaxed = true))

    @Test
    fun `an untouched player store reads as nothing changed`() = runBlocking {
        val box = player.playerSettings.first()
        assertFalse(interfaceExtrasChanged(box) || nextExtrasChanged(box) || sourceExtrasChanged(box, false) || audioExtrasChanged(box) || videoExtrasChanged(box, false))
        assertFalse(bufferingByHand(box))
        assertEquals(0, playbackFixesChanged(box, releaseDecoder = false, zeroDoviLevel5 = false))
    }

    @Test
    fun `an untouched layout store reads as nothing changed`() = runBlocking {
        val store = LayoutPreferenceDataStore(factory, profiles)
        val box = LayoutSettingsUiState(
            catalogTypeSuffixEnabled = store.catalogTypeSuffixEnabled.first(), homeImdbRatingsVisibility = store.homeImdbRatingsVisibility.first(),
            heroDescriptionAutoScrollEnabled = store.heroDescriptionAutoScrollEnabled.first(), useEpisodeThumbnailsInCw = store.useEpisodeThumbnailsInCw.first(),
            cwEpisodesLeftEnabled = store.cwEpisodesLeftEnabled.first(), nextUpFromFurthestEpisode = store.nextUpFromFurthestEpisode.first(),
            showUnairedNextUp = store.showUnairedNextUp.first(), continueWatchingSortMode = store.continueWatchingSortMode.first(),
            alwaysShowLandscapeClearlogo = store.alwaysShowLandscapeClearlogo.first(), addonLandscapeBackdropLogo = store.addonLandscapeBackdropLogo.first(),
            showLibraryBadge = store.showLibraryBadge.first(), detailButtonLabels = store.detailButtonLabels.first(),
            episodeOptionsOverlayStyle = store.episodeOptionsOverlayStyle.first(), episodeSynopsisUnderRow = store.episodeSynopsisUnderRow.first(),
            randomEpisodeEnabled = store.randomEpisodeEnabled.first(), preferExternalMetaAddonDetail = store.preferExternalMetaAddonDetail.first(),
            showFullReleaseDate = store.showFullReleaseDate.first()
        )
        assertFalse("Home content", homeExtrasChanged(box))
        assertFalse("Continue watching", continueExtrasChanged(box))
        assertFalse("Posters", posterExtrasChanged(box))
        assertFalse("Details page", detailExtrasChanged(box))
    }

    @Test
    fun `the torrent page starts from what the torrent store reads`() {
        val stored = TorrentSettingsData()
        val page = P2pSettingsUi()
        assertEquals(listOf(stored.hideTorrentStats, stored.torrentProfile, stored.cacheSize), listOf(page.hideStats, page.profile, page.cacheSize))
    }

    @Test
    fun `Automatic keeps the numbers set by hand`() = runBlocking {
        val model = PlaybackSettingsViewModel(
            player, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true)
        )
        model.setBufferEngineEnabled(true)
        model.setParallelNetworkEnabled(true)
        model.setBufferTargetSizeMb(240)
        model.setParallelConnectionCount(6)
        val mine = player.playerSettings.first()
        assertTrue(bufferingByHand(mine))
        repeat(2) { model.setBufferingAutomatic() }
        val now = player.playerSettings.first()
        assertFalse(bufferingByHand(now))
        assertEquals(mine.bufferSettings.targetBufferSizeMb, now.bufferSettings.targetBufferSizeMb)
        assertEquals(mine.parallelConnectionCount, now.parallelConnectionCount)
        // The same with native memory on, where a viewer can have changed the numbers too.
        model.setBufferTargetSizeMb(200)
        val saved = stores.getValue("player_settings")
        saved.edit { it[nativeOn] = true }
        model.setBufferingAutomatic()
        val native = player.playerSettings.first()
        assertEquals(false, saved.data.value[nativeOn])
        assertFalse(bufferingByHand(native))
        assertEquals(200, native.bufferSettings.targetBufferSizeMb)
        assertEquals(mine.parallelConnectionCount, native.parallelConnectionCount)
    }

    // A plain test has no Android version and reads native memory as off, so these look at the stored keys.
    private val nativeOn = booleanPreferencesKey("nuvio_performance_mode_enabled")
    private val allowLarge = booleanPreferencesKey("allow_large_target_buffer")
    private val target = intPreferencesKey("target_buffer_size_mb")
    private val connections = intPreferencesKey("parallel_connection_count")
    private val minBuffer = intPreferencesKey("min_buffer_ms")
    private val maxBuffer = intPreferencesKey("max_buffer_ms")
    private val backBuffer = intPreferencesKey("back_buffer_duration_ms")

    /** Follows the memory of the machine the test runs on. */
    private val limitMb = MemoryBudget.maxBufferMb(0)

    private suspend fun storeWithLargeNumbers(native: Boolean): MemoryStore {
        player.setBufferEngineEnabled(true)
        return stores.getValue("player_settings").also { saved ->
            // The store brings old defaults up to date by itself first.
            withTimeout(5_000) { saved.data.first { it[booleanPreferencesKey("migration_target_buffer_size_reduced_done")] == true } }
            saved.edit {
                it[nativeOn] = native
                it[allowLarge] = true
                it[target] = limitMb + 100
                it[connections] = 16
                it[minBuffer] = 200_000
                it[maxBuffer] = 280_000
                it[backBuffer] = 240_000
            }
        }
    }

    @Test
    fun `leaving native memory brings its numbers down to what normal memory allows`() = runBlocking {
        val saved = storeWithLargeNumbers(native = true)
        player.leaveNuvioPerformanceMode()
        val now = saved.data.value
        assertEquals(listOf(false, false), listOf(now[nativeOn], now[allowLarge]))
        assertEquals(limitMb, now[target])
        assertEquals(8, now[connections])
        val ahead = BufferAhead.limitMs(nativeMemory = false)
        assertEquals(listOf(ahead, ahead, 120_000), listOf(now[minBuffer], now[maxBuffer], now[backBuffer]))
        player.leaveNuvioPerformanceMode()
        assertEquals(now, saved.data.value)
    }

    @Test
    fun `leaving native memory keeps numbers that fit and stores none that were not set`() = runBlocking {
        val saved = storeWithLargeNumbers(native = true)
        saved.edit {
            it[target] = 100
            it[connections] = 4
            it[maxBuffer] = 60_000
            it.remove(minBuffer)
            it.remove(backBuffer)
        }
        val before = saved.data.value
        player.leaveNuvioPerformanceMode()
        assertEquals(before.toMutablePreferences().also { it[nativeOn] = false; it[allowLarge] = false }.toPreferences(), saved.data.value.toPreferences())
    }

    @Test
    fun `with native memory off nothing changes`() = runBlocking {
        val saved = storeWithLargeNumbers(native = false)
        val before = saved.data.value
        player.leaveNuvioPerformanceMode()
        assertEquals(before, saved.data.value)
    }

    @Test
    fun `a search for a buffer row opens the rows`() {
        val rows = SETTINGS_SEARCH_ENTRIES.filter { it.playback == PlaybackSection.BUFFER_NETWORK }
        assertEquals(listOf(R.string.settings_buffering), rows.filterNot(::isBufferingRow).map { it.title })
        assertTrue(rows.size > 10)
        assertFalse(SETTINGS_SEARCH_ENTRIES.filter { it.playback != PlaybackSection.BUFFER_NETWORK }.any(::isBufferingRow))
    }
}
