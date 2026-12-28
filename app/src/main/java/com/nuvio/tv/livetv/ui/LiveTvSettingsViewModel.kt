package com.nuvio.tv.livetv.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.data.LiveTvStatus
import com.nuvio.tv.livetv.model.EpgSource
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.LiveUserState
import com.nuvio.tv.livetv.model.PlaylistSource
import com.nuvio.tv.livetv.parental.ParentalControls
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LiveTvSettingsViewModel @Inject constructor(
    private val repository: LiveTvRepository,
    private val prefs: LiveTvPreferences,
    val driveSync: com.nuvio.tv.livetv.sync.LiveTvDriveSync,
    val onDemand: com.nuvio.tv.livetv.ondemand.OnDemandRepository,
    private val posterResolver: com.nuvio.tv.livetv.data.LiveTvPosterResolver,
    private val matcher247: com.nuvio.tv.livetv.data.LiveTv247Matcher,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val posterStore: com.nuvio.tv.livetv.data.LiveTvPosterStore,
    private val updateStorage: com.nuvio.tv.updater.UpdateStorageMaintenance,
    private val streamLinks: com.nuvio.tv.data.local.StreamLinkCacheDataStore
) : ViewModel() {
    val storage = kotlinx.coroutines.flow.MutableStateFlow<com.nuvio.tv.livetv.data.IptvStorageSnapshot?>(null)
    val storageBusy = kotlinx.coroutines.flow.MutableStateFlow(false)
    val storageMessage = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    fun measureStorage(clean: Boolean = false) {
        if (storageBusy.value) return
        storageBusy.value = true
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val before = com.nuvio.tv.livetv.data.IptvStorageReport.scan(context)
                val installerInUse = clean && !updateStorage.clean()
                if (clean) {
                    repository.maintainStorage()
                    onDemand.maintainStorage()
                    posterStore.prune()
                    streamLinks.pruneAllProfiles()
                }
                val after = com.nuvio.tv.livetv.data.IptvStorageReport.scan(context)
                storage.value = after
                storageMessage.value = if (clean) "${com.nuvio.tv.livetv.data.IptvStorageSnapshot.size((before.totalBytes - after.totalBytes).coerceAtLeast(0))} reclaimed. Recordings and source selections kept."
                    else "Includes database journals. Recordings are never removed by cleanup."
                if (clean && onDemand.shrinkingNeedsSpace()) storageMessage.value += " More free space is needed to finish shrinking the catalogue."
                if (installerInUse) storageMessage.value += " Close the Android installer and clean again to remove the update download."
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { storageMessage.value = "Couldn't complete storage maintenance. Try again when imports and playback finish." }
            finally { storageBusy.value = false }
        }
    }

    val playlists: StateFlow<List<PlaylistSource>> =
        prefs.playlists.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val epgSources: StateFlow<List<EpgSource>> =
        prefs.epgSources.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val settings: StateFlow<LiveTvSettings> =
        prefs.settings.stateIn(viewModelScope, SharingStarted.Eagerly, LiveTvSettings())
    val userState: StateFlow<LiveUserState> =
        prefs.userState.stateIn(viewModelScope, SharingStarted.Eagerly, LiveUserState())
    val hiddenChannelEntries = combine(repository.channels, userState.distinctUntilChanged { a, b ->
        a.hiddenChannels == b.hiddenChannels && a.sportsOnlyChannels == b.sportsOnlyChannels &&
            a.hiddenGroups == b.hiddenGroups && a.sportsOnlyGroups == b.sportsOnlyGroups &&
            a.shownSportsChannels == b.shownSportsChannels && a.lockedGroups == b.lockedGroups
    }, settings, ParentalControls.unlocked) { channels, user, live, _ ->
        hiddenGuideChannelEntries(channels, user, live)
    }.flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val status: StateFlow<LiveTvStatus> = repository.status
    /** Expiry and connections per playlist, when the provider gives them. */
    val accounts: StateFlow<Map<String, com.nuvio.tv.livetv.model.PlaylistAccount>> =
        prefs.playlistAccounts.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    init {
        viewModelScope.launch { onDemand.checkContent() }
        repository.ensureLoaded()
        driveSync.start()
    }

    fun update(transform: (LiveTvSettings) -> LiveTvSettings) {
        viewModelScope.launch { prefs.updateSettings(transform) }
    }

    /** Settings that change which programs are kept need the guide re-read. */
    fun updateAndReloadEpg(transform: (LiveTvSettings) -> LiveTvSettings) {
        viewModelScope.launch {
            prefs.updateSettings(transform)
            repository.refreshEpgOnly()
        }
    }

    fun addPlaylist(name: String, url: String, userAgent: String) =
        viewModelScope.launch { repository.addPlaylist(name, url, userAgent) }

    suspend fun addonCatalogs() = repository.addonCatalogs()

    fun addAddonPlaylist(catalog: com.nuvio.tv.livetv.data.AddonLiveChannels.Catalog) =
        viewModelScope.launch { repository.addAddonPlaylist(catalog) }

    fun addStalker(source: PlaylistSource) =
        viewModelScope.launch {
            repository.addStalker(source)
            onDemand.refreshSoon()
        }

    fun addXtream(name: String, server: String, user: String, pass: String, importVod: Boolean = true, importLive: Boolean = true) =
        viewModelScope.launch {
            repository.addXtream(name, server, user, pass, importVod, importLive)
            onDemand.refreshSoon()
        }

    fun savePlaylist(source: PlaylistSource) = viewModelScope.launch {
        val before = playlists.value.firstOrNull { it.id == source.id }
        val onlyImportOptions = before != null && source.copy(importVod = if (source.isM3u) before.importVod else source.importVod, vodMovies = before.vodMovies, vodSeries = before.vodSeries,
            vodMovieCategories = before.vodMovieCategories, vodSeriesCategories = before.vodSeriesCategories,
            vodSourceOnly = before.vodSourceOnly) == before
        if (onlyImportOptions) prefs.updatePlaylists { values -> values.map { if (it.id == source.id) source else it } }
        else repository.updatePlaylist(source)
        // Movies & series just switched on: import this provider now, whenever it was last
        // imported (switched off earlier, it had its titles removed but still counted as
        // "imported recently", so nothing came back for up to a day).
        if (source.supportsVod && source.importVod && source.enabled && before?.importVod == false) onDemand.refreshNow(source.id)
        else onDemand.refreshSoon()
    }
    /**
     * "Update now" on a playlist. A login with TV channels off only has On Demand to update, so
     * its movies and series are re-imported straight away (and Live TV isn't touched).
     */
    fun updatePlaylistNow(source: PlaylistSource) = viewModelScope.launch {
        if (source.isM3u && source.importVod) {
            repository.refreshInternal(forcePlaylists = false, forceEpg = false, forceIds = setOf(source.id))
            onDemand.refreshNow(source.id)
            return@launch
        }
        repository.updatePlaylist(source)
        if (source.supportsVod && source.importVod && !source.liveEnabled) onDemand.refreshNow(source.id)
        else onDemand.refreshSoon()
    }
    fun removePlaylist(id: String) = viewModelScope.launch {
        repository.removePlaylist(id)
        onDemand.refreshSoon() // its movies and series go too
    }
    fun setPlaylistLogoSource(id: String, logoSource: String) =
        viewModelScope.launch { repository.setPlaylistLogoSource(id, logoSource) }
    fun setPlaylistEnabled(id: String, enabled: Boolean) = viewModelScope.launch {
        repository.setPlaylistEnabled(id, enabled)
        // Its movies and series go away with it, and come back (imported again) when re-enabled.
        val pl = playlists.value.firstOrNull { it.id == id }
        if (enabled && pl != null && pl.supportsVod && pl.importVod) onDemand.refreshNow(id) else onDemand.refreshSoon()
    }
    fun movePlaylist(id: String, delta: Int) = viewModelScope.launch { repository.movePlaylist(id, delta) }

    fun addEpg(name: String, url: String) = viewModelScope.launch { repository.addEpg(name, url) }
    fun saveEpg(source: EpgSource) = viewModelScope.launch { repository.updateEpg(source) }
    fun removeEpg(id: String) = viewModelScope.launch { repository.removeEpg(id) }
    fun setEpgEnabled(id: String, enabled: Boolean) = viewModelScope.launch { repository.setEpgEnabled(id, enabled) }

    fun refreshAll() = repository.refreshAll(force = true)

    fun unhideChannels(keys: Set<String>) = viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
        val groups = repository.channels.value.asSequence().filter { it.key in keys }.associate { it.key to it.groupId }
        prefs.updateHiddenChannels(show = keys, hide = emptySet(), groupByChannel = groups)
    }
    fun unhideGroup(id: String) = viewModelScope.launch { prefs.setGroupHidden(id, false) }
    fun unhideAllGroups() = viewModelScope.launch { prefs.clearHiddenGroups() }
    fun clearFavorites() = viewModelScope.launch { prefs.clearFavorites() }
    fun clearRecent() = viewModelScope.launch { prefs.clearRecent() }
    fun resetChannelEdits() = viewModelScope.launch { prefs.resetChannelEdits() }
    fun resetGroupEdits() = viewModelScope.launch { prefs.resetGroupEdits() }
    fun resetChannelOrder() = viewModelScope.launch { prefs.resetChannelOrder() }
    fun clearVodHidden() = viewModelScope.launch { prefs.clearVodHiddenCategories() }

    val posterTest = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Settings → "Test poster lookup". */
    /** Forgets every Live TV poster and show info, so they're fetched again from your addons. */
    fun clearPosterData() {
        posterResolver.clearAll() // also empties the saved posters, 24/7 matches included
        matcher247.clear()
    }

    fun testPoster(title: String) = viewModelScope.launch {
        posterTest.value = "Searching…"
        posterTest.value = runCatching { posterResolver.diagnose(title) }.getOrElse { "Test failed: ${it.message}" }
    }
    fun removeReminder(channelKey: String, startMs: Long) = viewModelScope.launch { prefs.removeReminder(channelKey, startMs) }
    fun clearChannelCopies() = viewModelScope.launch { prefs.clearChannelCopies() }
    fun resetEpgAssignments() = viewModelScope.launch {
        prefs.clearEpgOverrides()
        repository.rematchEpg()
    }
    fun deleteCustomGroup(id: String) = viewModelScope.launch { prefs.deleteCustomGroup(id) }

    fun groupLabel(id: String): String {
        userState.value.customGroups.firstOrNull { it.id == id }?.let { return it.name }
        userState.value.groupNames[id]?.let { return it }
        repository.channels.value.firstOrNull { it.groupId == id }?.let { return it.group }
        return id.substringAfter("::")
    }
}

internal fun hiddenGuideChannelEntries(
    channels: List<LiveChannel>, user: LiveUserState, live: LiveTvSettings
): List<Pair<String, String>> {
    if (user.hiddenChannels.isEmpty() && user.sportsOnlyChannels.isEmpty() && user.sportsOnlyGroups.isEmpty()) return emptyList()
    val missing = (user.hiddenChannels + user.sportsOnlyChannels).toMutableSet()
    return buildList<Pair<String, String>> {
        for (channel in channels) {
            val explicitlyHidden = missing.remove(channel.key)
            val sportsOnly = !user.isHiddenFromSports(channel) && user.isHiddenFromGuide(channel)
            if (!explicitlyHidden && !sportsOnly) continue
            if (ParentalControls.isLocked(channel.groupId, channel.group, live, user.lockedGroups) ||
                (ParentalControls.enabled(live) && live.lockAdultContent && ParentalControls.isAdult(channel.name))) continue
            val label = "${channel.number}  ${channel.name}"
            add(channel.key to if (sportsOnly) "$label (Sports Hub only)" else label)
        }
        // Explicit hides also survive a disabled playlist.
        missing.forEach { key ->
            val label = key.substringAfterLast('|').substringBefore('#')
            add(key to if (key in user.sportsOnlyChannels) "$label (Sports Hub only)" else label)
        }
    }.sortedBy { it.first }
}
