package com.nuvio.tv.livetv.multiview

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.livetv.data.EpgDatabase
import com.nuvio.tv.livetv.data.LiveTvChannelStore
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.model.ChannelGroup
import com.nuvio.tv.livetv.model.EpgProgram
import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveTvSettings
import com.nuvio.tv.livetv.model.LiveUserState
import com.nuvio.tv.livetv.parental.ParentalControls
import com.nuvio.tv.livetv.player.LiveTvPlaybackController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Only picker permissions and a small "on now" lookup from the stored guide for the channels on
 * screen; no guide loading, refresh loop, or single-player owner.
 */
@HiltViewModel
class MultiviewViewModel @Inject constructor(
    channelStore: LiveTvChannelStore,
    val playback: LiveTvPlaybackController,
    profileManager: ProfileManager,
    repository: LiveTvRepository,
    private val guideDb: EpgDatabase,
    private val preferences: LiveTvPreferences,
) : ViewModel() {
    init {
        // A restored route may bypass both the guide and the optional Live TV startup preload.
        repository.ensureLoaded()
    }

    val activeProfileId: StateFlow<Int> = profileManager.activeProfileId

    // Keep this small policy snapshot current in the background for safe native resume.
    val playlists = preferences.playlists.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val accounts = preferences.playlistAccounts.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    // null while permissions are loading. An empty result is a valid decision for a locked profile.
    val allowedChannels: StateFlow<List<LiveChannel>?> = combine(
        allowedLiveTvChannelsFlow(channelStore.displayChannels, preferences.userState, preferences.settings),
        playlists.filterNotNull(), accounts.filterNotNull(),
    ) { channels, sources, _ ->
        channels.filter { c ->
            sources.any { it.id == c.sourceId && it.liveEnabled }
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun startFailure(channel: LiveChannel, active: List<LiveChannel>): String? {
        val sources = playlists.value ?: return "Playlist information is still loading. Retry shortly."
        val limits = accounts.value ?: return "Provider information is still loading. Retry shortly."
        // Safe support evidence: account counters only, never a login, channel key or stream URL.
        val account = limits[channel.sourceId]
        android.util.Log.i("Multiview", "Provider preflight: ${channel.sourceName}, maximum=${account?.maxConnections ?: 0}, " +
            "reportedActive=${account?.activeConnections ?: 0}, ownedPanes=${active.count { it.sourceId == channel.sourceId }}")
        return MultiviewConnectionPolicy.denial(channel, active, sources, limits)
    }

    /** The play bar's darkness ("Bar darkness"), which every panel over the video follows. */
    val panelBackground: StateFlow<String> = preferences.settings.map { it.panelBackground }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "darker")

    /** What the guide's lists are built from; the picker follows the guide's group and channel order. */
    private class PickerInput(val channels: List<LiveChannel>, val user: LiveUserState, val settings: LiveTvSettings,
        val ranks: Map<String, Int>)

    private val pickerInput: StateFlow<PickerInput?> = combine(
        channelStore.displayChannels,
        preferences.userState,
        preferences.settings,
        ParentalControls.unlocked,
        repository.providerGroupRanks,
    ) { channels, user, settings, _, ranks ->
        // Favorites, Recently Watched and All channels are always offered here, even if hidden in the guide.
        PickerInput(channels, user, settings.copy(showFavoritesGroup = true, showRecentGroup = true, showAllChannelsGroup = true), ranks)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * The picker's groups in the guide's order: Favorites and Recently Watched, then your own and the
     * playlists' groups as "Reorder groups" set them (the provider's order for any you haven't placed).
     * Locked and empty groups are left out.
     */
    val pickerGroups: StateFlow<List<MultiviewGroup>> = combine(pickerInput.filterNotNull(), allowedChannels.filterNotNull()) { input, permitted ->
        val ui = buildMultiviewGuide(input.channels, input.user, input.settings, null, "", true, providerRanks = input.ranks)
        val allowed = allowedKeys(ui.allVisibleChannels).intersect(allowedKeys(permitted))
        val sourceNames = HashMap<String, String>().also { m -> input.channels.forEach { m.putIfAbsent(it.sourceId, it.sourceName) } }
        ui.groups.asSequence()
            .filter { it.id != ChannelGroup.SEARCH && it.id != ChannelGroup.ALL && !it.locked }
            .map { g ->
                // Your own groups can hold channels from hidden playlist groups, which Multiview can't play.
                val count = if (g.id.startsWith(ChannelGroup.CUSTOM_PREFIX)) {
                    input.user.customGroups.firstOrNull { it.id == g.id }?.channelKeys?.distinct()?.count { it in allowed } ?: 0
                } else if (g.sourceId != null && permitted.none { it.sourceId == g.sourceId }) 0 else g.count
                MultiviewGroup(g.id, g.title, count, g.sourceId, g.sourceId?.let { sourceNames[it] })
            }
            .filter { it.count > 0 }
            .toList()
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** One group's channels (null = All channels) in the guide's order, including "Reorder channels". */
    suspend fun channelsIn(groupId: String?): List<MultiviewChannelOption> = withContext(Dispatchers.Default) {
        val input = pickerInput.value ?: return@withContext emptyList()
        val ui = buildMultiviewGuide(input.channels, input.user, input.settings, groupId ?: ChannelGroup.ALL, "", true,
            exactGroup = true, providerRanks = input.ranks)
        val allowed = allowedKeys(ui.allVisibleChannels).intersect(allowedKeys(allowedChannels.value.orEmpty()))
        ui.channels.asSequence().filter { it.key in allowed }.distinctBy { it.key }
            .map { MultiviewChannelOption(it.key, it.name, it.number, it.group) }.toList()
    }

    private fun allowedKeys(visible: List<LiveChannel>): Set<String> = visible.mapTo(HashSet(visible.size)) { it.key }

    val use24HourClock: StateFlow<Boolean> = preferences.settings.map { it.use24HourClock }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** The Live TV "Backup channel" setting (switch to another copy when a channel won't play). */
    val autoBackup: StateFlow<Boolean> = preferences.settings.map { it.autoBackupChannel }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    private val backupIndex = allowedChannels.filterNotNull().map { list -> list.groupBy { com.nuvio.tv.livetv.ui.backupName(it.name) } }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /**
     * A copy of [failed] from another playlist (other playlists first), skipping [tried], as the
     * full-screen player picks one: same name ignoring quality notes, never another local station.
     */
    fun backupFor(failed: LiveChannel, tried: Set<String>): LiveChannel? {
        if (!autoBackup.value) return null
        val index = backupIndex.value
        val name = com.nuvio.tv.livetv.ui.backupName(failed.name)
        if (name.length < 2) return null
        val note = com.nuvio.tv.livetv.ui.stationNote(failed.name)
        return index[name].orEmpty().asSequence()
            .filter { it.key != failed.key && it.key !in tried && it.sourceId != failed.sourceId }
            .filter { c -> val b = com.nuvio.tv.livetv.ui.stationNote(c.name); note == null || b == null || note == b }
            .sortedBy { if (it.sourceId != failed.sourceId) 0 else 1 }
            .firstOrNull()
    }

    /** The Live TV "Auto-reconnect" setting, for panes whose stream drops. */
    val autoReconnect: StateFlow<Boolean> = preferences.settings.map { it.autoReconnect }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** What's on now on each of these channels, read straight from the stored guide (no listings kept). */
    suspend fun nowOn(keys: Collection<String>): Map<String, EpgProgram> = withContext(Dispatchers.IO) {
        if (keys.isEmpty()) return@withContext emptyMap()
        val shift = preferences.settings.first().epgOffsetMinutes * 60_000L
        val now = System.currentTimeMillis()
        buildMap {
            guideDb.visitCurrentPrograms(now - shift, keys) { key, p ->
                put(key, if (shift == 0L) p else p.copy(startMs = p.startMs + shift, stopMs = p.stopMs + shift))
            }
        }
    }
}
