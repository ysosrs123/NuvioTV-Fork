package com.nuvio.tv.ui.screens.stream

import com.nuvio.tv.core.streamrules.ListSort
import com.nuvio.tv.core.streamrules.StreamChoice
import com.nuvio.tv.core.streamrules.StreamRules
import com.nuvio.tv.core.streamrules.Tier
import com.nuvio.tv.core.streamrules.TitleKind
import com.nuvio.tv.data.local.StreamListSort
import com.nuvio.tv.core.util.TtffTrace
import android.content.Context
import android.util.Log
import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.R
import com.nuvio.tv.core.debrid.DebridStreamPresentation
import com.nuvio.tv.core.debrid.DirectDebridResolveResult
import com.nuvio.tv.ui.screens.player.SourceFailoverSelection
import com.nuvio.tv.core.debrid.DirectDebridResolver
import com.nuvio.tv.core.debrid.DirectDebridStreamPreparer
import com.nuvio.tv.core.party.PartyPlayerRule
import com.nuvio.tv.core.plugin.PluginManager
import com.nuvio.tv.core.plugin.pluginSearchKey
import com.nuvio.tv.core.plugin.PluginSearchSummary
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.torrent.TorrentSettings
import com.nuvio.tv.core.torrent.TorrentService
import com.nuvio.tv.core.torrent.TorrentState
import com.nuvio.tv.core.player.AutoPlaySelection
import com.nuvio.tv.core.player.FilenameEpisodeMatcher
import com.nuvio.tv.core.player.StreamQualityRank
import com.nuvio.tv.core.player.PrefetchedSelectionGate
import com.nuvio.tv.core.player.SelectionOutcome
import com.nuvio.tv.core.player.SelectionSnapshot
import com.nuvio.tv.core.player.StreamAutoPlayPolicy
import com.nuvio.tv.core.player.StreamAutoPlaySelector
import com.nuvio.tv.core.player.UsenetBestQualityWait
import com.nuvio.tv.core.tracking.TrackingMediaKind
import com.nuvio.tv.core.tracking.TrackingMediaReference
import com.nuvio.tv.core.tracking.TrackingScrobbleCoordinator
import com.nuvio.tv.core.tracking.buildTrackingMediaReference
import com.nuvio.tv.core.stream.StreamListHandOver
import com.nuvio.tv.core.streams.StreamBadgePresentation
import com.nuvio.tv.core.streams.YouTubeStreamResolver
import com.nuvio.tv.data.local.PlayerPreference
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.local.StreamBadgeSettingsDataStore
import com.nuvio.tv.data.local.StreamLinkCacheDataStore
import com.nuvio.tv.data.local.BingeGroupCacheDataStore
import com.nuvio.tv.data.mediaserver.ServerPlayback
import com.nuvio.tv.data.mediaserver.ServerPlaybackTarget
import com.nuvio.tv.data.mediaserver.ServerStreams
import com.nuvio.tv.data.mediaserver.serverPlaybackMessageRes
import com.nuvio.tv.data.repository.lateGroupsMissingFrom
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBadge
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.StreamDebridCacheState
import com.nuvio.tv.domain.model.enabledAddons
import com.nuvio.tv.domain.model.flattenInSearchOrder
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.domain.repository.StreamRepository
import com.nuvio.tv.domain.repository.WatchProgressRepository
import com.nuvio.tv.ui.components.SourceChipItem
import com.nuvio.tv.ui.components.SourceChipStatus
import com.nuvio.tv.ui.screens.player.StreamSidecarSubtitles
import com.nuvio.tv.ui.util.localizedGenreLabel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

private const val TAG = "StreamScreenViewModel"
private const val MAX_NOT_CACHED_FALLBACKS = 3
private const val DIRECT_AUTOPLAY_HARD_TIMEOUT_MS = 60_000L
private const val STREAM_FILTER_PAGE_SIZE = 100
private const val FIRST_CARDS = 12
private const val FIND_WORD_AFTER_MS = 150L
private const val BADGE_PUBLISH_INTERVAL_NS = 300_000_000L

@HiltViewModel
class StreamScreenViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val streamRepository: StreamRepository,
    private val addonRepository: AddonRepository,
    private val pluginManager: PluginManager,
    private val metaRepository: MetaRepository,
    private val playerSettingsDataStore: PlayerSettingsDataStore,
    private val streamLinkCacheDataStore: StreamLinkCacheDataStore,
    private val streamBadgePresentation: StreamBadgePresentation,
    streamBadgeSettingsDataStore: StreamBadgeSettingsDataStore,
    private val bingeGroupCacheDataStore: BingeGroupCacheDataStore,
    private val torrentSettings: TorrentSettings,
    private val watchProgressRepository: WatchProgressRepository,
    private val trackingScrobbleCoordinator: TrackingScrobbleCoordinator,
    private val directDebridResolver: DirectDebridResolver,
    private val directDebridStreamPreparer: DirectDebridStreamPreparer,
    private val debridStreamPresentation: DebridStreamPresentation,
    private val debridSettingsDataStore: com.nuvio.tv.data.local.DebridSettingsDataStore,
    private val youTubeStreamResolver: YouTubeStreamResolver,
    private val externalPlaybackTracker: com.nuvio.tv.core.player.ExternalPlaybackTracker,
    val rewatchConsentRepository: com.nuvio.tv.data.simkl.SimklRewatchConsentRepository,
    private val subtitleRepository: com.nuvio.tv.domain.repository.SubtitleRepository,
    private val subtitleFileCache: com.nuvio.tv.core.player.SubtitleFileCache,
    private val torrentService: TorrentService,
    private val usenetSourceSettings: com.nuvio.tv.core.usenet.UsenetSourceSettings,
    private val serverStreams: ServerStreams,
    private val serverPlayback: ServerPlayback,
    thumbnailCopyDebrid: com.nuvio.tv.core.debrid.ThumbnailCopyDebrid,
    private val partyRuntime: com.nuvio.tv.core.party.PartyRuntime,
    private val profileManager: com.nuvio.tv.core.profile.ProfileManager,
    private val scoutMixSession: com.nuvio.tv.core.player.ScoutMixSession,
    savedStateHandle: SavedStateHandle,
    private val ratingLimits: com.nuvio.tv.core.ratinglimit.RatingLimitGate,
    private val profileSync: com.nuvio.tv.core.sync.ProfileSyncService,
    private val profileLocks: com.nuvio.tv.data.local.ProfileLockStateDataStore,
    private val streamRulesSource: com.nuvio.tv.core.streamrules.StreamRulesSource,
    private val filterWords: com.nuvio.tv.data.local.StreamFilterWords
) : ViewModel() {

    private val _mixHasNoSources = MutableStateFlow(false)
    /** A mix episode picking its own source found none: the page closes and the mix tries another. */
    val mixHasNoSources: StateFlow<Boolean> = _mixHasNoSources.asStateFlow()

    data class RatingPinRequest(
        val owner: com.nuvio.tv.domain.model.UserProfile,
        val ownerHasPin: Boolean,
        val profileName: String,
        val certification: String?,
        val limit: com.nuvio.tv.core.ratinglimit.RatingLimit
    )

    private val _ratingPin = MutableStateFlow<RatingPinRequest?>(null)
    val ratingPin: StateFlow<RatingPinRequest?> = _ratingPin.asStateFlow()
    private val _ratingPinError = MutableStateFlow<String?>(null)
    val ratingPinError: StateFlow<String?> = _ratingPinError.asStateFlow()
    private val _ratingPinWorking = MutableStateFlow(false)
    val ratingPinWorking: StateFlow<Boolean> = _ratingPinWorking.asStateFlow()

    private fun ratingTitleId(): String = contentId ?: videoId

    private fun startWhenRatingFits() {
        viewModelScope.launch {
            val check = ratingLimits.check(playbackProfileId, ratingTitleId(), contentType)
            if (check !is com.nuvio.tv.core.ratinglimit.RatingCheck.NeedsPin) {
                loadStreams()
                return@launch
            }
            val profiles = profileManager.profiles.value
            val owner = profiles.firstOrNull { it.isPrimary }
            if (owner == null) {
                loadStreams()
                return@launch
            }
            val request = RatingPinRequest(
                owner = owner,
                ownerHasPin = profileLocks.pinEnabled.first()[owner.id] == true,
                profileName = profiles.firstOrNull { it.id == playbackProfileId }?.name.orEmpty(),
                certification = check.certification,
                limit = check.limit
            )
            if (partyHostMedia != null) {
                runCatching { partyRuntime.party.leaveParty() }
                _partyBlocked.value = request
            } else {
                _ratingPin.value = request
            }
        }
    }

    private val _partyBlocked = MutableStateFlow<RatingPinRequest?>(null)
    val partyBlocked: StateFlow<RatingPinRequest?> = _partyBlocked.asStateFlow()

    fun clearRatingPinError() {
        _ratingPinError.value = null
    }

    fun submitRatingPin(pin: String) {
        val request = _ratingPin.value ?: return
        if (!request.ownerHasPin || _ratingPinWorking.value) return
        _ratingPinWorking.value = true
        viewModelScope.launch {
            val answer = profileSync.verifyProfilePin(request.owner.id, pin)
            _ratingPinWorking.value = false
            answer.onSuccess { verify ->
                if (verify.unlocked) {
                    ratingLimits.unlock(playbackProfileId, ratingTitleId(), contentType)
                    _ratingPinError.value = null
                    _ratingPin.value = null
                    loadStreams()
                } else {
                    _ratingPinError.value = if (verify.retryAfterSeconds > 0) {
                        context.getString(R.string.profile_pin_locked, verify.retryAfterSeconds)
                    } else {
                        context.getString(R.string.profile_pin_incorrect)
                    }
                }
            }.onFailure {
                _ratingPinError.value = context.getString(R.string.profile_pin_verify_error)
            }
        }
    }

    /** Latest debrid stream preferences for TRaSH-aligned auto-pick ranking. */
    @Volatile
    private var latestDebridStreamPreferences: com.nuvio.tv.domain.model.DebridStreamPreferences? = null

    init {
        viewModelScope.launch {
            streamRulesSource.rules.drop(1).collect { rules ->
                if (rules.plainList) {
                    sortOverride = null
                    visitFilters = emptyMap()
                    visitNames = NameFilter()
                    shownMore = emptySet()
                }
                if (_uiState.value.allStreams.isNotEmpty()) recut()
            }
        }
        viewModelScope.launch {
            streamRulesSource.bestArrived.collect {
                val listed = _uiState.value.allStreams
                if (listed.isNotEmpty()) scheduleRanking(listed)
            }
        }
        viewModelScope.launch {
            debridSettingsDataStore.settings.collect { settings ->
                if (latestDebridStreamPreferences != settings.streamPreferences) ranking = null
                latestDebridStreamPreferences = settings.streamPreferences
            }
        }
    }
    private var autoPlayHandledForSession = false
    private var ttffSourcesReadyMarked = false
    private var directAutoPlayModeInitializedForSession = false
    private var directAutoPlayFlowEnabledForSession = false
    private var isTorrentStreamStarted = false
    private var streamLoadJob: Job? = null
    private var streamLoadScope: kotlinx.coroutines.CoroutineScope? = null
    private var streamLoadCompleted = false
    private val usenetPrefetchOwner = Any()
    private var usenetSelectionStarted = false
    private var sourceChipErrorDismissJob: Job? = null
    private var sessionFillJob: Job? = null
    private var lateServerJob: Job? = null
    private var pendingCacheSaveJob: Job? = null
    private var playedFallbackSource: Stream? = null
    private var streamBadgePresentationJob: Job? = null
    private var streamFilterExpandJob: Job? = null
    @Volatile private var streamFilterFullList: List<Stream> = emptyList()
    @Volatile
    private var listSort = StreamListSort.SOURCE_ORDER
    @Volatile
    private var listInputs: AutoPlaySelection.Inputs? = null
    @Volatile
    private var ranking: StreamRanking? = null
    @Volatile
    private var baseRanking: StreamRanking? = null
    @Volatile
    private var sortOverride: ListSort? = null
    @Volatile
    private var visitFilters: Map<FilterKey, FilterState> = emptyMap()
    @Volatile
    private var visitNames = NameFilter()
    private var wordJob: Job? = null
    @Volatile private var shownMore: Set<Tier> = emptySet()
    private val listOrderLock = Any()
    private var listOrderJob: Job? = null
    @Volatile private var rankedAiringSeason: Int? = null
    @Volatile private var rankedRuntimeMs: Long? = null
    private var streamBadgePresentationRequestId = 0L
    private val computedBadges = ConcurrentHashMap<String, List<StreamBadge>>()
    private val badgeCheckedKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()
    @Volatile private var playbackMetaVideos: List<Video>? = null

    private val embeddedStreamGroupName: String by lazy {
        context.getString(R.string.stream_embedded_group)
    }
    private val embeddedStreamFallbackName: String by lazy {
        context.getString(R.string.stream_embedded_fallback_name)
    }

    private val videoId: String = savedStateHandle["videoId"] ?: ""
    private val contentType: String = savedStateHandle["contentType"] ?: ""
    private val title: String = savedStateHandle["title"] ?: ""
    private val poster: String? = savedStateHandle.getOptionalString("poster")
    private val backdrop: String? = savedStateHandle.getOptionalString("backdrop")
    private val logo: String? = savedStateHandle.getOptionalString("logo")
    private val season: Int? = savedStateHandle.get<String>("season")?.toIntOrNull()
    private val episode: Int? = savedStateHandle.get<String>("episode")?.toIntOrNull()

    val pluginSearchSummary: StateFlow<PluginSearchSummary?> = pluginManager
        .searchSummary(pluginSearchKey(contentType, videoId, season, episode))
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val pluginNames: StateFlow<Map<String, String>> = pluginManager.scrapers
        .map { list -> list.associate { it.id to it.name } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    private val episodeName: String? = savedStateHandle.getOptionalString("episodeName")
    private val runtime: Int? = savedStateHandle.get<String>("runtime")?.toIntOrNull()
    private val genres: String? = savedStateHandle.getOptionalString("genres")
    private val year: String? = savedStateHandle.getOptionalString("year")
    private val contentId: String? = savedStateHandle.getOptionalString("contentId")
    private val contentName: String? = savedStateHandle.getOptionalString("contentName")
    private val contentLanguage: String? = savedStateHandle.getOptionalString("contentLanguage")
    private fun animeTitle(): Boolean = TitleKind.isAnime(contentType, genresOf(_uiState.value.genres ?: genres), videoId)

    /** The season being played while it still airs, from the title's episode list once that is known. */
    private fun airingSeason(): Int? {
        if (season == null) return null
        val metaId = contentId ?: videoId.substringBefore(":")
        val episodes = playbackMetaVideos ?: metaRepository.getCachedMeta(contentType, metaId)?.videos
        return TitleKind.airingSeason(season, episodes)
    }
    private val playbackProfileId: Int = savedStateHandle.get<String>("profileId")?.toIntOrNull()
        ?: profileManager.activeProfileId.value
    private val manualSelection: Boolean = savedStateHandle.get<String>("manualSelection")
        ?.toBooleanStrictOrNull()
        ?: false
    private val pickForMe: Boolean = !manualSelection &&
        savedStateHandle.get<String>("pickForMe")?.toBooleanStrictOrNull() == true
    private val streamCacheKey: String = "${contentType.lowercase()}|$videoId"
    private val partyHostMedia: com.nuvio.tv.core.party.PartyMedia? =
        partyRuntime.guestMediaFor(videoId, season, episode)
    val isPartyJoin: Boolean get() = partyHostMedia != null
    private val autoSelectionOff: Boolean = manualSelection || partyHostMedia != null
    private var partyPickDone = false
    private val copyPrePick = StreamCopyPrePick(
        context, thumbnailCopyDebrid, serverPlayback, directDebridResolver, debridSettingsDataStore.settings,
        identity = videoId,
        title = if (season != null && episode != null) "$contentType|$videoId|$season|$episode"
            else "${contentType.ifBlank { "movie" }}|${contentId ?: videoId}|-1|-1",
        season = season,
        episode = episode,
    )

    /** Set while this picker is choosing a source for a watch party: rows show how they compare with the host's file. */
    val partyFingerprint: com.nuvio.tv.core.party.PartyFingerprint? = partyHostMedia?.fingerprint

    private val _uiState = MutableStateFlow(
        StreamScreenUiState(
            videoId = videoId,
            contentType = contentType,
            title = title,
            poster = poster,
            backdrop = backdrop,
            logo = logo,
            season = season,
            episode = episode,
            episodeName = episodeName,
            runtime = runtime,
            genres = genres,
            year = year,
            listView = StreamListView(plain = streamRulesSource.now().plainList)
        )
    )
    val uiState: StateFlow<StreamScreenUiState> = _uiState.asStateFlow()
    private val heldSources = com.nuvio.tv.data.repository.MemoryHolders.Count { _uiState.value.allStreams.size }

    init {
        com.nuvio.tv.data.repository.MemoryHolders.trackSources(heldSources)
    }
    val watchProgress = run {
        val id = contentId ?: videoId.substringBefore(":")
        if (season != null && episode != null) {
            watchProgressRepository.getEpisodeProgress(id, season, episode, playbackProfileId)
        } else {
            watchProgressRepository.getProgress(id, playbackProfileId)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val streamBadgeSettings = streamBadgeSettingsDataStore.settings
    /** Kept here, like [ownSourceText], so a return from the player finds them read; null only the first time. */
    internal val savedBadgeSettings = streamBadgeSettings.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    /** AIOStreams by its manifest, for a copy the viewer renamed. */
    private val aioStreams = MutableStateFlow<Set<String>>(emptySet())
    internal val ownSourceText = combine(
        debridSettingsDataStore.settings.map(OwnSourceLayout::of), streamRulesSource.decidingAddons, aioStreams
    ) { layout, deciding, renamed -> OwnSourceText(layout, deciding + renamed) }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val partyState = partyRuntime.state

    val playerPreference = combine(
        playerSettingsDataStore.playerSettings.map { it.playerPreference },
        partyState.map { it.isActive }
    ) { saved, partyActive -> PartyPlayerRule.preferenceFor(saved, partyActive) }
        .distinctUntilChanged()

    val p2pEnabled = torrentSettings.settings
        .map { it.p2pEnabled }
        .distinctUntilChanged()

    fun enableP2p() = torrentSettings.setP2pEnabled(true)

    private inline fun updateUiStateIfChanged(
        transform: (StreamScreenUiState) -> StreamScreenUiState
    ) {
        _uiState.update { state ->
            val next = transform(state)
            if (next == state) state else next
        }
    }

    private fun publishStreamBadges() {
        if (computedBadges.isEmpty()) return
        updateUiStateIfChanged { state ->
            val updatedAddonStreams = withComputedBadges(state.addonStreams, computedBadges) { it.badgeMergeKey() }
            if (updatedAddonStreams === state.addonStreams) return@updateUiStateIfChanged state
            val updatedAllStreams = updatedAddonStreams.flattenInSearchOrder()
            state.copy(addonStreams = updatedAddonStreams, allStreams = updatedAllStreams)
                .withCut(viewOf(updatedAllStreams, state.selectedAddonFilter))
        }
    }

    private fun scheduleStreamBadgePresentation() {
        // A running job picks up whatever has arrived when it finishes its current pass.
        if (streamBadgePresentationJob?.isActive == true) return

        streamBadgePresentationJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            // Nothing can match without active filters, so skip rebuilding the
            // stream lists for every chunk.
            if (!streamBadgePresentation.hasActiveFilters()) return@launch
            while (true) {
                val pending = _uiState.value.addonStreams
                    .flatMap { it.streams }
                    .filter { it.badgeMergeKey() !in badgeCheckedKeys }
                if (pending.isEmpty()) break
                var unpublished = false
                var lastPublishNs = System.nanoTime()
                for (chunk in pending.chunked(5)) {
                    ensureActive()
                    val chunkGroup = AddonStreams(addonName = "", addonLogo = null, streams = chunk)
                    val badgedChunk = streamBadgePresentation.apply(listOf(chunkGroup))
                        .firstOrNull()?.streams ?: chunk
                    badgedChunk.forEachIndexed { index, badged ->
                        val original = chunk.getOrNull(index) ?: return@forEachIndexed
                        val key = original.badgeMergeKey()
                        if (badged !== original) {
                            computedBadges[key] = badged.badges
                            unpublished = true
                        }
                        badgeCheckedKeys.add(key)
                    }
                    if (unpublished && System.nanoTime() - lastPublishNs >= BADGE_PUBLISH_INTERVAL_NS) {
                        ensureActive()
                        publishStreamBadges()
                        unpublished = false
                        lastPublishNs = System.nanoTime()
                    }
                }
                ensureActive()
                if (unpublished) publishStreamBadges()
            }
        }
    }

    init {
        if (usenetSourceSettings.available) viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // Links kept by earlier versions still hold their indexer's API key: take it out.
            runCatching {
                val sources = usenetSourceSettings.read()
                if (sources.indexers.isNotEmpty()) streamLinkCacheDataStore.rewriteNzbUrls {
                    com.nuvio.tv.core.usenet.BuiltInUsenetService.withoutApiKeys(it, sources)
                }
            }
        }
        if (usenetSourceSettings.available) viewModelScope.launch {
            // A release tried while this list is shown is labelled: moved to the end when it failed for good.
            val unplayable = com.nuvio.tv.core.usenet.UnplayableReleases.get(context)
            unplayable.revision.drop(1).collect { arrangeUsenetOutcomes(unplayable) }
        }
        viewModelScope.launch {
            _uiState
                .map { state -> state.directAutoPlayMessage to state.directAutoPlayProgress }
                .distinctUntilChanged()
                .collectLatest { (message, progress) ->
                    externalPlaybackTracker.updateAutoNextOverlayStatus(message, progress)
                }
        }
        if (autoSelectionOff) {
            // Returning from a playback error: keep the user on stream selection.
            autoPlayHandledForSession = true
            directAutoPlayModeInitializedForSession = true
            directAutoPlayFlowEnabledForSession = false
            _uiState.update {
                it.copy(
                    isDirectAutoPlayFlow = false,
                    showDirectAutoPlayOverlay = false,
                    autoPlayDecided = true,
                    autoPlayStream = null,
                    autoPlayPlaybackInfo = null,
                    directAutoPlayMessage = null
                )
            }
        }
        loadMissingMetaDetailsIfNeeded()
        startWhenRatingFits()
    }

    private fun SavedStateHandle.getOptionalString(key: String): String? {
        return get<String>(key)?.takeIf { it.isNotBlank() }
    }

    fun onEvent(event: StreamScreenEvent) {
        when (event) {
            is StreamScreenEvent.OnAddonFilterSelected -> filterByAddon(event.addonName)
            is StreamScreenEvent.OnStreamSelected -> {
                usenetSelectionStarted = true
                cancelStreamsLoad()
            }
            StreamScreenEvent.OnAutoPlayConsumed -> {
                if (autoPlayHandledForSession &&
                    _uiState.value.autoPlayStream == null &&
                    _uiState.value.autoPlayPlaybackInfo == null
                ) {
                    return
                }
                autoPlayHandledForSession = true
                directAutoPlayFlowEnabledForSession = false
                // Don't dismiss overlay if external player is active - it should
                // stay visible until user returns from external player.
                val keepOverlay = externalPlaybackTracker.isTracking
                updateUiStateIfChanged {
                    it.copy(
                        autoPlayStream = null,
                        autoPlayPlaybackInfo = null,
                        isDirectAutoPlayFlow = false,
                        showDirectAutoPlayOverlay = if (keepOverlay) true else false,
                        directAutoPlayMessage = null
                    )
                }
            }
            StreamScreenEvent.OnRefresh -> {
                updateUiStateIfChanged {
                    it.copy(
                        isLoading = true,
                        error = null,
                        selectedAddonFilter = null,
                        filteredStreams = emptyList()
                    )
                }
                loadStreams(forceRefresh = true)
            }
            StreamScreenEvent.OnRetry -> loadStreams()
            StreamScreenEvent.OnBackPress -> { /* Handle in screen */ }
            StreamScreenEvent.OnResume -> {
                hostInForeground.value = true
                usenetSelectionStarted = false
                prefetchTopUsenet()
                if (!externalPlaybackTracker.isTracking) {
                    streamRepository.setLocalPluginSearchPaused(false)
                }
                // Reattach to the repository-owned session if playback stopped
                // this screen's collector before every source finished.
                if (!streamLoadCompleted && streamLoadJob == null) {
                    loadStreams()
                } else {
                    scheduleStreamBadgePresentation()
                }
            }
        }
    }

    fun cancelStreamsLoad() {
        if (!usenetSelectionStarted) com.nuvio.tv.core.usenet.UsenetSidecar.peek()?.cancelPrefetch(usenetPrefetchOwner)
        streamLoadScope?.cancel()
        streamLoadScope = null
        streamLoadJob = null
        streamBadgePresentationJob?.cancel()
        streamBadgePresentationRequestId += 1
        updateUiStateIfChanged { it.copy(isLoading = false) }
    }

    private fun shouldUseDirectAutoPlayFlow(
        playerPreference: PlayerPreference,
        streamAutoPlayMode: StreamAutoPlayMode
    ): Boolean {
        return streamAutoPlayMode != StreamAutoPlayMode.MANUAL
    }

    private fun loadStreams(forceRefresh: Boolean = false) {
        usenetSelectionStarted = false
        if (forceRefresh) com.nuvio.tv.core.usenet.UsenetSidecar.peek()?.cancelPrefetch(usenetPrefetchOwner)
        streamRepository.setLocalPluginSearchPaused(false)
        TtffTrace.begin("streams_load_start")
        ttffSourcesReadyMarked = false
        streamLoadScope?.cancel()
        streamLoadScope = null
        streamLoadJob = null
        streamBadgePresentationJob?.cancel()
        streamBadgePresentationRequestId += 1
        if (forceRefresh || _uiState.value.addonStreams.isEmpty()) {
            computedBadges.clear()
            badgeCheckedKeys.clear()
        }
        sourceChipErrorDismissJob?.cancel()
        sessionFillJob?.cancel()
        lateServerJob?.cancel()
        val newScope = kotlinx.coroutines.CoroutineScope(viewModelScope.coroutineContext + kotlinx.coroutines.SupervisorJob())
        streamLoadScope = newScope
        directDebridResolver.warmUp()
        streamLoadJob = newScope.launch {
            streamLoadCompleted = false
            // LOAD_SPLIT: on a StreamPrefetchCache hit the addon scrape is already
            // done, yet sources_ready can still take about a second. These
            // marks attribute that residual: three sequential DataStore reads run
            // before the scrape is even built, and applySuccess does ordering,
            // badge-merge and chip-merge work on Main afterwards. Logging only.
            val loadSplitT0 = SystemClock.elapsedRealtime()
            val playerSettings = playerSettingsDataStore.playerSettings.first().forMixPick(pickForMe)
            val newListSort = playerSettings.streamListSort
            synchronized(listOrderLock) {
                if (newListSort != listSort) {
                    listSort = newListSort
                    listOrderJob?.cancel()
                    listOrderJob = null
                    ranking = null
                    baseRanking = null
                }
            }
            android.util.Log.i(TAG, "LOAD_SPLIT playerSettings=${SystemClock.elapsedRealtime() - loadSplitT0}ms")
            if (latestDebridStreamPreferences == null) {
                latestDebridStreamPreferences = debridSettingsDataStore.settings.first().streamPreferences
            }
            if (autoSelectionOff) {
                directAutoPlayModeInitializedForSession = true
                directAutoPlayFlowEnabledForSession = false
                autoPlayHandledForSession = true
            } else if (!directAutoPlayModeInitializedForSession) {
                directAutoPlayFlowEnabledForSession = shouldUseDirectAutoPlayFlow(
                    playerPreference = playerSettings.playerPreference,
                    streamAutoPlayMode = playerSettings.streamAutoPlayMode
                )
                // In MANUAL mode, still enable direct auto-play if a persisted
                // binge group exists - same behavior as playNextEpisode in the player.
                if (!directAutoPlayFlowEnabledForSession &&
                    playerSettings.streamAutoPlayPreferBingeGroupForNextEpisode &&
                    playerSettings.streamAutoPlayReuseBingeGroup
                ) {
                    val bingeSplitT0 = SystemClock.elapsedRealtime()
                    val hasBingeGroup = contentId?.let { bingeGroupCacheDataStore.get(it) } != null
                    android.util.Log.i(TAG, "LOAD_SPLIT bingeGroup=${SystemClock.elapsedRealtime() - bingeSplitT0}ms")
                    if (hasBingeGroup) {
                        directAutoPlayFlowEnabledForSession = true
                    }
                }
                directAutoPlayModeInitializedForSession = true
            }

            if (
                playerSettings.streamAutoPlayMode == StreamAutoPlayMode.REGEX_MATCH &&
                !StreamAutoPlayPolicy.isRegexSelectionConfigured(playerSettings.streamAutoPlayRegex)
            ) {
                directAutoPlayFlowEnabledForSession = false
                autoPlayHandledForSession = true
            }

            val directFlowActive = directAutoPlayFlowEnabledForSession
            var resolvedAutoPlayTarget = false

            if (directFlowActive) {
                updateUiStateIfChanged {
                    it.copy(
                        isDirectAutoPlayFlow = true,
                        showDirectAutoPlayOverlay = true,
                        autoPlayDecided = true,
                        directAutoPlayMessage = if (playerSettings.showPlayerLoadingStatus) {
                            context.getString(R.string.stream_finding_source)
                        } else {
                            null
                        }
                    )
                }
            } else {
                updateUiStateIfChanged {
                    it.copy(autoPlayDecided = true)
                }
            }

            if (!autoPlayHandledForSession && playerSettings.streamReuseLastLinkEnabled) {
                val cached = streamLinkCacheDataStore.getValid(
                    contentKey = streamCacheKey,
                    maxAgeMs = playerSettings.streamReuseLastLinkCacheHours * 60L * 60L * 1000L
                )
                // A Usenet release opens again like a chosen result, with today's providers, unless
                // it has failed since or no provider is enabled; the list then shows as usual.
                val cachedUsenet = cached?.nzbUrl?.let { nzbUrl ->
                    val sources = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        runCatching { usenetSourceSettings.read() }.getOrNull()
                    }
                    sources?.let { config ->
                        com.nuvio.tv.core.usenet.BuiltInUsenetService.restoredStream(nzbUrl, cached.streamName,
                            cached.releaseTitle, cached.videoSize, cached.publishedAt, config,
                            series = !contentType.equals("movie", ignoreCase = true))
                            ?.copy(usenetSeason = cached.usenetSeason, usenetEpisode = cached.usenetEpisode)?.also { restored ->
                            // No search lists it: its download and playback count for the indexer its link names.
                            com.nuvio.tv.core.usenet.BuiltInUsenetService.keptLinkIndexer(nzbUrl, config)?.let { indexer ->
                                com.nuvio.tv.core.usenet.UsenetSourceStats.get(context).remember(listOfNotNull(restored.nzbUrl),
                                    indexer.id, com.nuvio.tv.core.usenet.contentKindOf(contentType))
                            }
                        }
                    }?.takeUnless { com.nuvio.tv.core.usenet.UnplayableReleases.get(context).contains(it) }
                }
                if (cachedUsenet != null) {
                    autoPlayHandledForSession = true
                    resolvedAutoPlayTarget = true
                    updateUiStateIfChanged { it.copy(autoPlayStream = cachedUsenet, showDirectAutoPlayOverlay = true) }
                } else if (cached != null && cached.nzbUrl == null) {
                    autoPlayHandledForSession = true
                    resolvedAutoPlayTarget = true
                    val isCachedTorrent = cached.infoHash != null && cached.url.isNullOrBlank()
                    if (!isCachedTorrent) streamLinkCacheDataStore.markReplayed(streamCacheKey, cached)
                    val showOverlay = PartyPlayerRule.preferenceFor(
                        playerSettings.playerPreference,
                        partyState.value.isActive
                    ) == PlayerPreference.EXTERNAL
                    updateUiStateIfChanged {
                        it.copy(
                            autoPlayPlaybackInfo = StreamPlaybackInfo(
                                url = cached.url.takeIf { u -> u.isNotBlank() },
                                title = title,
                                streamName = cached.streamName,
                                year = cached.year ?: year,
                                isExternal = false,
                                isTorrent = isCachedTorrent,
                                infoHash = cached.infoHash,
                                ytId = null,
                                headers = cached.headers,
                                contentId = contentId ?: videoId.substringBefore(":"),
                                contentType = contentType,
                                contentName = contentName ?: title,
                                poster = poster,
                                backdrop = backdrop,
                                logo = logo,
                                videoId = videoId,
                                season = season,
                                episode = episode,
                                episodeTitle = episodeName,
                                bingeGroup = cached.bingeGroup,
                                profileId = playbackProfileId,
                                filename = cached.filename,
                                videoHash = cached.videoHash,
                                videoSize = cached.videoSize,
                                fileIdx = cached.fileIdx,
                                sources = cached.sources,
                                contentLanguage = cached.contentLanguage ?: contentLanguage,
                                audioDelayMs = cached.audioDelayMs,
                                audioDelayLanguage = cached.audioDelayLanguage,
                                clearKeys = cached.clearKeys,
                                addonName = cached.addonName,
                                addonLogo = cached.addonLogo,
                                streamDescription = cached.streamDescription,
                                fromLinkCache = true
                            ),
                            showDirectAutoPlayOverlay = showOverlay || it.showDirectAutoPlayOverlay,
                            isDirectAutoPlayFlow = showOverlay || it.isDirectAutoPlayFlow
                        )
                    }
                }
            }

            updateUiStateIfChanged {
                it.copy(
                    isLoading = forceRefresh || it.allStreams.isEmpty(),
                    error = null,
                    showDirectAutoPlayOverlay = if (directFlowActive) true else it.showDirectAutoPlayOverlay
                )
            }

            val isNativeServerRequest = serverStreams.isNativeRequest(videoId)
            val serverSourceNames = serverStreams.sources(contentType, videoId, season, episode).map { it.name }
            val preferredServerNames = serverStreams.preferredSourceNames(contentType, videoId)
            val serverFirstNames = if (playerSettings.streamAutoPlayMode != StreamAutoPlayMode.MANUAL) {
                serverStreams.autoPlayFirstNames(contentType, videoId)
            } else emptySet()
            val addonsSplitT0 = SystemClock.elapsedRealtime()
            val enabledAddons = addonRepository.getInstalledAddons().first().enabledAddons()
            aioStreams.value = enabledAddons.filter { com.nuvio.tv.core.streamrules.Aggregators.isAioStreams(it.id, it.name) }.mapTo(HashSet()) { it.displayName }
            // A title opened from a server asks the add-ons only when its ids lead to one they know,
            // so no add-on chips wait for it; their results still sort in the usual order.
            val installedAddons = if (isNativeServerRequest) emptyList() else enabledAddons
            android.util.Log.i(
                TAG,
                "LOAD_SPLIT installedAddons=${SystemClock.elapsedRealtime() - addonsSplitT0}ms " +
                    "preScrapeTotal=${SystemClock.elapsedRealtime() - loadSplitT0}ms"
            )
            val installedAddonOrder = enabledAddons.map { it.displayName }
            val usenetSources = if (usenetSourceSettings.available) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching { usenetSourceSettings.read() }.getOrNull()
                }
            } else {
                null
            }
            val usenetAddonsAbove = usenetSources?.addonsAbove
            val sourceOrder = com.nuvio.tv.core.usenet.BuiltInUsenetOrder.sourceOrder(enabledAddons, usenetAddonsAbove)
            val directDebridSourceNames = emptyList<String>()
            val directDebridAvailable = false
            val persistedBingeGroup = if (playerSettings.streamAutoPlayPreferBingeGroupForNextEpisode &&
                playerSettings.streamAutoPlayReuseBingeGroup) {
                contentId?.let { bingeGroupCacheDataStore.get(it) }
            } else null
            val persistedFilename = if (persistedBingeGroup != null) {
                contentId?.let { bingeGroupCacheDataStore.getFilename(it) }
            } else null
            val persistedInfoHash = if (persistedBingeGroup != null) {
                contentId?.let { bingeGroupCacheDataStore.getInfoHash(it) }
            } else null
            // The file the last episode played from, moved on to this episode's number, so the
            // same release is preferred inside the binge group.
            val bingeGroupNextFilename = persistedFilename?.let { bingeGroupNextFilename(it) }

            // Extracted so both selection call sites below, and future callers
            // that must predict the same winner (ranking during the prefetch,
            // pre-resolve), share one argument assembly. Every field here is
            // already a snapshot: playerSettings from one .first(),
            // installedAddonOrder from one getInstalledAddons().first(),
            // persistedBingeGroup from one cache read.
            val autoPlayInputs = AutoPlaySelection.Inputs(
                mode = playerSettings.streamAutoPlayMode,
                regexPattern = playerSettings.streamAutoPlayRegex,
                source = playerSettings.streamAutoPlaySource,
                installedAddonNames = installedAddonOrder.toSet(),
                selectedAddons = playerSettings.streamAutoPlaySelectedAddons,
                selectedPlugins = playerSettings.streamAutoPlaySelectedPlugins,
                preferredBingeGroup = persistedBingeGroup,
                listSort = playerSettings.streamListSort
            )
            listInputs = autoPlayInputs
            // Read once per load, never waited on: a pick must not start later because the settings are still loading.
            val loadRules = streamRulesSource.nowFor(titleRef())
            // What SeaDex lists may come in while the add-ons are still searching; the settings stay as they were read.
            fun rulesNow(): StreamRules = if (loadRules.isCustom) loadRules else loadRules.copy(best = streamRulesSource.nowFor(titleRef()).best)
            val usenetSearched = usenetSources?.ready == true && !isNativeServerRequest &&
                contentType.lowercase() in com.nuvio.tv.core.usenet.BUILT_IN_USENET_TYPES
            val usenetSelectable = UsenetBestQualityWait.usenetSelectable(
                source = playerSettings.streamAutoPlaySource,
                pluginsEnabled = com.nuvio.tv.core.build.AppFeaturePolicy.pluginsEnabled,
                selectedAddons = playerSettings.streamAutoPlaySelectedAddons,
                usenetName = com.nuvio.tv.core.usenet.BuiltInUsenetService.GROUP_NAME
            )
            val usenetHoldUntilMs = if (!directAutoPlayFlowEnabledForSession) 0L else UsenetBestQualityWait.holdUntilMs(
                mode = playerSettings.streamAutoPlayMode,
                timeoutSeconds = playerSettings.streamAutoPlayTimeoutSeconds,
                usenetSearched = usenetSearched,
                usenetSelectable = usenetSelectable
            )
            val usenetAnswered = MutableStateFlow(usenetHoldUntilMs == 0L)
            var usenetClockT0 = SystemClock.elapsedRealtime()
            fun noteUsenet(groups: List<AddonStreams>?) {
                if (usenetAnswered.value) return
                val listed = groups.orEmpty().any {
                    it.streams.any { stream -> stream.builtInUsenetRank != null }
                }
                if (listed || streamRepository.builtInUsenetAnswered(contentType, videoId, season, episode, usenetClockT0)) {
                    usenetAnswered.value = true
                }
            }
            fun usenetOwed(streams: List<Stream>): Boolean = UsenetBestQualityWait.owed(
                pickable = usenetSearched && usenetSelectable,
                listed = streams.any { it.builtInUsenetRank != null }
            ) { streamRepository.builtInUsenetAnswered(contentType, videoId, season, episode, usenetClockT0) }
            fun holdingForUsenet(): Boolean = UsenetBestQualityWait.holding(
                usenetHoldUntilMs, usenetAnswered.value, SystemClock.elapsedRealtime() - usenetClockT0
            )
            suspend fun awaitUsenet() {
                val remaining = UsenetBestQualityWait.remainingMs(
                    usenetHoldUntilMs, usenetAnswered.value, SystemClock.elapsedRealtime() - usenetClockT0
                )
                if (remaining <= 0L) return
                val heldT0 = SystemClock.elapsedRealtime()
                val answered = kotlinx.coroutines.withTimeoutOrNull(remaining) { usenetAnswered.first { it } } != null
                android.util.Log.i(TAG, "USENET_WAIT held=${SystemClock.elapsedRealtime() - heldT0}ms answered=$answered")
            }

            // Source priority: auto play may start before the slower add-ons answer, after the optional wait.
            var priorityWaitUntilMs = 0L
            var priorityLatest: List<AddonStreams>? = null
            suspend fun priorityAllowsStart(streams: List<Stream>, groups: List<AddonStreams>, applyAgain: suspend (List<AddonStreams>) -> Unit): Boolean {
                val rules = rulesNow().takeIf { !it.isCustom && it.sourcePriority != null } ?: return false
                if (!directAutoPlayFlowEnabledForSession || streams.isEmpty()) return false
                priorityLatest = groups
                val ready = withContext(Dispatchers.Default) {
                    val base = AutoPlaySelection.rulesFor(autoPlayInputs, latestDebridStreamPreferences, rules)
                    val answered = streams.mapTo(HashSet()) { com.nuvio.tv.core.streamrules.StreamReader.read(it).origin }
                    // A source that finished with nothing, failed, or was left out sends no stream, so ask what is still searching.
                    val allButPlugins = streamRepository.sourcesAnsweredExceptPlugins(contentType, videoId, season, episode)
                    val searching = streamRepository.sourcesStillSearching(contentType, videoId, season, episode)
                    rules.sourcePriority?.order?.filterTo(answered) { key ->
                        answeredBy(key, allButPlugins, searching, usenetOwed(streams))
                    }
                    StreamChoice.canStartNow(StreamChoice.rank(streams, base, runtimeMs = runtimeMs(), originalLanguage = contentLanguage, anime = animeTitle(),
                        airingSeason = airingSeason()), base, answered, com.nuvio.tv.core.player.BusyHosts.app.busyIn(streams))
                }
                if (!ready) return false
                val waitMs = rules.sourcePriority?.waitMs ?: 0L
                if (waitMs <= 0L) return true
                val now = SystemClock.elapsedRealtime()
                if (priorityWaitUntilMs == 0L) {
                    priorityWaitUntilMs = now + waitMs
                    launch {
                        kotlinx.coroutines.delay(waitMs)
                        if (!resolvedAutoPlayTarget && !autoPlayHandledForSession && !streamLoadCompleted) priorityLatest?.let { applyAgain(it) }
                    }
                    return false
                }
                return now >= priorityWaitUntilMs
            }

            var lateServers: List<AddonStreams> = emptyList()
            // [mayPick] is off for server links that came after the search: they join the list, they never start by themselves.
            suspend fun applySuccess(searchedGroups: List<AddonStreams>, isAllLoaded: Boolean, mayPick: Boolean = true) {
                val applyT0 = SystemClock.elapsedRealtime()
                val addonStreamGroups = searchedGroups +
                    lateGroupsMissingFrom(searchedGroups.mapTo(HashSet()) { it.addonName }, lateServers)
                val selectionRules = rulesNow()
                val orderedAddonStreams = StreamAutoPlaySelector.orderAddonStreams(
                    addonStreamGroups,
                    sourceOrder,
                    preferredServerNames
                )
                val applyOrderMs = SystemClock.elapsedRealtime() - applyT0

                // Preserve badges already computed by prior badge jobs so they
                // don't vanish when repository emits fresh (badge-less) streams.
                val existingBadgedStreams = _uiState.value.allStreams
                    .filter { it.badges.isNotEmpty() }
                    .associateBy { it.badgeMergeKey() }

                val mergedAddonStreams = if (existingBadgedStreams.isEmpty()) {
                    orderedAddonStreams
                } else {
                    orderedAddonStreams.map { group ->
                        group.copy(
                            streams = group.streams.map { stream ->
                                val existing = existingBadgedStreams[stream.badgeMergeKey()]
                                if (existing != null && stream.badges.isEmpty()) {
                                    stream.copy(badges = existing.badges)
                                } else {
                                    stream
                                }
                            }
                        )
                    }
                }

                val allStreams = mergedAddonStreams.flattenInSearchOrder()
                val applyBadgeMs = SystemClock.elapsedRealtime() - applyT0 - applyOrderMs
                // Results-page only: no extra search, delay, or request from details.
                prefetchTopUsenet(allStreams)
                val availableAddons = mergedAddonStreams.map { it.addonName }

                // A server set to go first gets its answer in before a binge group match can win.
                val waitForServerFirst = directAutoPlayFlowEnabledForSession && serverFirstNames.isNotEmpty() && !isAllLoaded &&
                    allStreams.none { it.addonName in serverFirstNames }
                // Early binge group match: if we have a persisted binge group, try to
                // match it immediately on every emission without waiting for all addons.
                val earlyBingeGroupMatch = if (
                    mayPick && !autoPlayHandledForSession && !resolvedAutoPlayTarget && persistedBingeGroup != null && !waitForServerFirst
                ) {
                    val debridPreferences = latestDebridStreamPreferences
                    withContext(Dispatchers.Default) {
                        bingeGroupFileMatch(
                            streams = allStreams,
                            bingeGroup = persistedBingeGroup,
                            nextFilename = bingeGroupNextFilename,
                            infoHash = persistedInfoHash,
                            debridPreferences = debridPreferences
                        ) ?: AutoPlaySelection.select(
                            streams = allStreams,
                            inputs = autoPlayInputs,
                            debridStreamPreferences = debridPreferences,
                            runtimeMs = runtimeMs(),
                            bingeGroupOnly = true,
                            rules = selectionRules,
                            originalLanguage = contentLanguage,
                            anime = animeTitle(),
                            airingSeason = airingSeason()
                        )
                    }.takeUnless { resolvedAutoPlayTarget || autoPlayHandledForSession }
                } else null
                val bingeGroupMatch = com.nuvio.tv.core.player.BusyHosts.app.early(earlyBingeGroupMatch)

                // Auto-select only after all addons have responded or the
                // configured timeout has elapsed. This gives slower addons a
                // chance to return higher-quality streams before the selector
                // picks from whatever is available.
                val onlyPluginsLeft = UsenetBestQualityWait.onlyPluginsLeft(
                    source = autoPlayInputs.source,
                    hasStreams = allStreams.isNotEmpty(),
                    allButPlugins = streamRepository.sourcesAnsweredExceptPlugins(contentType, videoId, season, episode),
                    usenetOwed = usenetOwed(allStreams)
                )
                val shouldAutoSelect = mayPick && !autoPlayHandledForSession && !resolvedAutoPlayTarget && (isAllLoaded || onlyPluginsLeft ||
                    priorityAllowsStart(allStreams, addonStreamGroups) { applySuccess(it, isAllLoaded = false) })
                // Ranking here, on Main.immediate, costs about 350-400 ms,
                // mostly inside DirectDebridStreamFilter.factsFor, so the
                // prefetch ranks seconds early instead. The gate below discards
                // the cached winner unless every setting that decided it still
                // holds, so a divergent pick is structurally excluded rather
                // than detected. src=live with a reason is the honest fallback
                // and must not be read as a win.
                val partyPick = partyHostMedia?.takeIf { mayPick && !partyPickDone }?.let { host ->
                    com.nuvio.tv.core.party.PartyStreamMatcher
                        .pick(host.fingerprint, allStreams) { it.partyFingerprint() }
                        ?.let(allStreams::get)
                }
                if (partyPick != null) {
                    partyPickDone = true
                } else if (isAllLoaded && !partyPickDone && partyHostMedia?.sharedUrl != null) {
                    partyPickDone = true
                    updateUiStateIfChanged { it.copy(autoPlayPlaybackInfo = partySharedLinkPlayback(partyHostMedia)) }
                }
                // A server set to go first wins as soon as it answers with the title.
                val serverFirst = if (
                    mayPick && directAutoPlayFlowEnabledForSession && serverFirstNames.isNotEmpty() &&
                    !autoPlayHandledForSession && !resolvedAutoPlayTarget
                ) {
                    val debridPreferences = latestDebridStreamPreferences
                    withContext(Dispatchers.Default) {
                        com.nuvio.tv.core.player.serverFirstPick(allStreams, serverFirstNames) { own ->
                            AutoPlaySelection.select(
                                streams = own,
                                inputs = autoPlayInputs.allowing(serverFirstNames),
                                debridStreamPreferences = debridPreferences,
                                runtimeMs = runtimeMs(),
                                rules = selectionRules,
                                originalLanguage = contentLanguage,
                                anime = animeTitle(),
                                airingSeason = airingSeason()
                            )
                        }
                    }.takeUnless { resolvedAutoPlayTarget || autoPlayHandledForSession }
                } else null
                val firstAutoPlayStream = partyPick ?: serverFirst ?: bingeGroupMatch.now ?: if (!shouldAutoSelect) {
                    null
                } else {
                    val gateT0 = SystemClock.elapsedRealtime()
                    val outcome = PrefetchedSelectionGate.resolve(
                        prefetched = com.nuvio.tv.core.stream.StreamPrefetchCache.selectionFor(
                            type = contentType,
                            videoId = videoId,
                            season = season,
                            episode = episode
                        )?.takeUnless { com.nuvio.tv.core.player.BusyHosts.app.isBusy(it.winner) },
                        snapshot = SelectionSnapshot(
                            inputs = autoPlayInputs,
                            installedAddonOrder = installedAddonOrder,
                            preferences = latestDebridStreamPreferences,
                            preferredServerNames = preferredServerNames,
                            rulesVersion = AutoPlaySelection.rulesVersion(selectionRules),
                            runtimeMs = AutoPlaySelection.rankedLength(selectionRules, runtimeMs())
                        ),
                        streams = allStreams,
                        identityOf = { it.badgeMergeKey() }
                    )
                    when (outcome) {
                        is SelectionOutcome.Hit -> {
                            android.util.Log.i(
                                TAG,
                                "R2_SELECT src=prefetch " +
                                    "ms=${SystemClock.elapsedRealtime() - gateT0}"
                            )
                            outcome.stream
                        }
                        is SelectionOutcome.Live -> {
                            val debridPreferences = latestDebridStreamPreferences
                            val ranked = withContext(Dispatchers.Default) {
                                AutoPlaySelection.select(
                                    streams = allStreams,
                                    inputs = autoPlayInputs,
                                    debridStreamPreferences = debridPreferences,
                                    runtimeMs = runtimeMs(),
                                    rules = selectionRules,
                                    originalLanguage = contentLanguage,
                                    anime = animeTitle(),
                                    airingSeason = airingSeason()
                                )
                            }
                            val live = ranked.takeUnless { resolvedAutoPlayTarget || autoPlayHandledForSession }
                            android.util.Log.i(
                                TAG,
                                "R2_SELECT src=live reason=${outcome.reason} " +
                                    "ms=${SystemClock.elapsedRealtime() - gateT0}"
                            )
                            live
                        }
                    }
                }
                val selectedAutoPlayStream = firstAutoPlayStream
                    ?: bingeGroupMatch.lastResort?.takeIf { shouldAutoSelect && !resolvedAutoPlayTarget && !autoPlayHandledForSession }
                // APPLY_SPLIT: a residual of up to ~900 ms sits between the
                // stream list arriving and the sources_ready mark below. Everything
                // timed here runs on Dispatchers.Main.immediate via viewModelScope,
                // and applySuccess runs twice -- once at isAllLoaded=false and again
                // on flow completion -- so order and badge work is paid twice while
                // the ranking is paid once. selectAutoPlayStream fans out to
                // StreamQualityRank.rank, which derives facts from every stream name.
                // Logging only.
                val applySelectMs = SystemClock.elapsedRealtime() - applyT0 - applyOrderMs - applyBadgeMs
                android.util.Log.i(
                    TAG,
                    "APPLY_SPLIT allLoaded=$isAllLoaded groups=${mergedAddonStreams.size} " +
                        "streams=${allStreams.size} order=${applyOrderMs}ms badge=${applyBadgeMs}ms " +
                        "select=${applySelectMs}ms ranked=$shouldAutoSelect " +
                        "total=${SystemClock.elapsedRealtime() - applyT0}ms"
                )
                if (shouldAutoSelect && !ttffSourcesReadyMarked) {
                    ttffSourcesReadyMarked = true
                    TtffTrace.mark("sources_ready")
                }
                if (selectedAutoPlayStream != null) {
                    TtffTrace.mark("auto_selected")
                    resolvedAutoPlayTarget = true
                }

                // Never in the way of auto-play, whose pick goes out with the update below.
                if (selectedAutoPlayStream == null && !_uiState.value.showDirectAutoPlayOverlay) readFirstCards(allStreams)
                val currentFilter = _uiState.value.selectedAddonFilter?.takeIf { it in availableAddons }
                val cut = viewOf(allStreams, currentFilter)
                val fullFiltered = cut.streams
                streamFilterFullList = fullFiltered
                val currentPageSize = _uiState.value.filteredStreams.size
                val isFirstLoad = currentPageSize == 0
                val paginatedStreams = if (isFirstLoad && fullFiltered.size > STREAM_FILTER_PAGE_SIZE) {
                    fullFiltered.subList(0, STREAM_FILTER_PAGE_SIZE)
                } else {
                    fullFiltered
                }

                updateUiStateIfChanged {
                    it.copy(
                        isLoading = false,
                        addonStreams = mergedAddonStreams,
                        allStreams = allStreams,
                        filteredStreams = paginatedStreams,
                        listView = cut.view,
                        selectedAddonFilter = currentFilter,
                        availableAddons = availableAddons,
                        sourceChips = mergeSourceChipStatuses(
                            existing = _uiState.value.sourceChips,
                            succeededNames = mergedAddonStreams.map { it.addonName }
                        ),
                        // Preserve an already-resolved stream: the post-collect
                        // "isAllLoaded=true" pass re-runs the selector with
                        // shouldAutoSelect=false once a target is resolved, and
                        // would otherwise clobber the real pick with null before
                        // Compose observes it.
                        autoPlayStream = selectedAutoPlayStream ?: it.autoPlayStream,
                        error = null,
                        // A Usenet release (a reused one) still opening behind the overlay: the
                        // list must not show, or a press on it would open another source over it.
                        showDirectAutoPlayOverlay = if (!mayPick) {
                            it.showDirectAutoPlayOverlay
                        } else if (directAutoPlayFlowEnabledForSession || it.autoPlayPlaybackInfo != null ||
                            streamResolutionJob?.isActive == true) {
                            true
                        } else {
                            false
                        }
                    )
                }
                publishStreamBadges()
                scheduleStreamBadgePresentation()
            }

            if (shouldAttemptEmbeddedMetaStreamLookup()) {
                getEmbeddedStreamsFromMeta()?.let { embeddedAddonStreams ->
                    Log.d(
                        TAG,
                        "Using embedded video streams for videoId=$videoId count=${embeddedAddonStreams.streams.size}"
                    )
                    applySuccess(listOf(embeddedAddonStreams), isAllLoaded = true)
                    updateSourceChipsForEmbedded(embeddedAddonStreams.addonName)
                    if (directAutoPlayFlowEnabledForSession && !resolvedAutoPlayTarget) {
                        directAutoPlayFlowEnabledForSession = false
                        updateUiStateIfChanged {
                            it.copy(
                                isDirectAutoPlayFlow = false,
                                showDirectAutoPlayOverlay = false,
                                directAutoPlayMessage = null
                            )
                        }
                    }
                    return@launch
                }
            }

            val alreadySucceededNames = if (forceRefresh) {
                emptySet()
            } else {
                _uiState.value.addonStreams.mapTo(linkedSetOf()) { it.addonName }
            }
            updateSourceChipsForFetchStart(
                installedAddons = installedAddons,
                directDebridSourceNames = directDebridSourceNames,
                serverSourceNames = serverSourceNames,
                includePlugins = !isNativeServerRequest,
                alreadySucceededNames = alreadySucceededNames
            )

            var lastSuccessData: List<AddonStreams>? = null
            var partialHandedOver = false
            var listFailed = false
            var autoSelectTriggered = false
            var timeoutElapsed = false
            var heldAtEnd = false
            var debridPreparationLaunched = false
            val isUnlimitedTimeout = playerSettings.streamAutoPlayTimeoutSeconds == PlayerSettings.STREAM_AUTOPLAY_TIMEOUT_UNLIMITED

            fun launchDirectDebridPreparationIfNeeded(streamGroups: List<AddonStreams>) {
                if (debridPreparationLaunched || streamGroups.none { group -> group.streams.any { it.isReadyForDebridPreparation() } }) {
                    return
                }
                debridPreparationLaunched = true
                // Off the main thread: each prepared link rewrites the whole stream list,
                // and the badge job can make that update retry many times.
                viewModelScope.launch(kotlinx.coroutines.Dispatchers.Default) {
                    directDebridStreamPreparer.prepare(
                        streams = _uiState.value.allStreams,
                        season = season,
                        episode = episode,
                        playerSettings = playerSettings,
                        installedAddonNames = installedAddonOrder.toSet(),
                        runtimeMs = runtimeMs()
                    ) { original, prepared ->
                        updateUiStateIfChanged { state ->
                            val updatedGroups = directDebridStreamPreparer.replacePreparedStream(
                                groups = state.addonStreams,
                                original = original,
                                prepared = prepared
                            )
                            if (updatedGroups == state.addonStreams) {
                                state
                            } else {
                                val updatedAllStreams = updatedGroups.flatMap { addonStreams ->
                                    addonStreams.streams
                                }
                                state.copy(addonStreams = updatedGroups, allStreams = updatedAllStreams)
                                    .withCut(viewOf(updatedAllStreams, state.selectedAddonFilter))
                            }
                        }
                    }
                }
            }

            usenetClockT0 = SystemClock.elapsedRealtime()
            val streamLoadInner = launch {
                // A completed details-page prefetch is emitted here as one
                // Success followed by completion -- exactly the shape of a very
                // fast scrape -- so the collect below and the post-collect
                // isAllLoaded=true pass behave identically. A miss returns the
                // live repository flow unchanged.
                com.nuvio.tv.core.stream.StreamPrefetchCache.streamsFor(
                    repository = streamRepository,
                    type = contentType,
                    videoId = videoId,
                    season = season,
                    episode = episode,
                    forceRefresh = forceRefresh,
                    priorityBingeGroup = persistedBingeGroup,
                    contentId = contentId
                )
                    // Each emission carries the FULL accumulated
                    // list and applySuccess reprocesses all of it (ordering,
                    // badge merge, chip merge) on Main. conflate() drops
                    // intermediate emissions that arrive while a presentation
                    // pass is still running: zero added latency for a lone
                    // addon, and burst arrivals from many addons collapse to
                    // one pass over the latest accumulation. The final
                    // emission is always delivered.
                    .conflate()
                    .collect { result ->
                    when (result) {
                        is NetworkResult.Success -> {
                            lastSuccessData = result.data
                            noteUsenet(result.data)
                            applySuccess(result.data, isAllLoaded = false)
                            launchDirectDebridPreparationIfNeeded(result.data)

                            if (autoSelectTriggered || resolvedAutoPlayTarget || autoPlayHandledForSession) {
                                // Already resolved — nothing more to do.
                            } else if (timeoutElapsed) {
                                // Timeout elapsed: run full auto-select (binge
                                // group preferred, then fallback to mode).
                                applySuccess(result.data, isAllLoaded = true)
                                if (resolvedAutoPlayTarget) {
                                    autoSelectTriggered = true
                                } else if (directAutoPlayFlowEnabledForSession && !isUnlimitedTimeout) {
                                    // Bounded/instant timeout: no match found.
                                    // If there are still torrents with a pending
                                    // debrid cache check, wait for the next emission
                                    // (which will carry the CACHED/NOT_CACHED result)
                                    // instead of showing the picker immediately.
                                    val hasCheckingTorrents = result.data.any { group ->
                                        group.streams.any { s ->
                                            s.isTorrent() && s.debridCacheStatus?.state == com.nuvio.tv.domain.model.StreamDebridCacheState.CHECKING
                                        }
                                    }
                                    if (!hasCheckingTorrents) {
                                        autoPlayHandledForSession = true
                                        directAutoPlayFlowEnabledForSession = false
                                        updateUiStateIfChanged {
                                            it.copy(
                                                isDirectAutoPlayFlow = false,
                                                showDirectAutoPlayOverlay = false,
                                                directAutoPlayMessage = null
                                            )
                                        }
                                    }
                                }
                            } else if (directFlowActive && persistedBingeGroup != null && serverFirstNames.isEmpty()) {
                                // Before timeout: eagerly check binge group only
                                // (no fallback to FIRST_STREAM/REGEX yet). If a
                                // match is found we can start playback immediately
                                // without waiting for the full timeout.
                                val orderedStreams = StreamAutoPlaySelector.orderAddonStreams(
                                    result.data, sourceOrder, preferredServerNames
                                )
                                val allStreams = orderedStreams.flattenInSearchOrder()
                                val debridPreferences = latestDebridStreamPreferences
                                val selectionRules = rulesNow()
                                val earlyMatch = withContext(Dispatchers.Default) {
                                    bingeGroupFileMatch(
                                        streams = allStreams,
                                        bingeGroup = persistedBingeGroup,
                                        nextFilename = bingeGroupNextFilename,
                                        infoHash = persistedInfoHash,
                                        debridPreferences = debridPreferences
                                    ) ?: AutoPlaySelection.select(
                                        streams = allStreams,
                                        inputs = autoPlayInputs,
                                        debridStreamPreferences = debridPreferences,
                                        runtimeMs = runtimeMs(),
                                        bingeGroupOnly = true,
                                        rules = selectionRules,
                                        originalLanguage = contentLanguage,
                                        anime = animeTitle(),
                                        airingSeason = airingSeason()
                                    )
                                }.takeUnless { resolvedAutoPlayTarget || autoPlayHandledForSession }
                                    .let { com.nuvio.tv.core.player.BusyHosts.app.early(it).now }
                                if (earlyMatch != null) {
                                    resolvedAutoPlayTarget = true
                                    autoSelectTriggered = true
                                    updateUiStateIfChanged {
                                        it.copy(
                                            autoPlayStream = earlyMatch,
                                            showDirectAutoPlayOverlay = true
                                        )
                                    }
                                }
                            }
                            if (resolvedAutoPlayTarget && !partialHandedOver) {
                                partialHandedOver = true
                                handOverToPlayer(result.data, partial = true)
                            }
                        }
                        is NetworkResult.Error -> {
                            listFailed = true
                            if (directAutoPlayFlowEnabledForSession) {
                                directAutoPlayFlowEnabledForSession = false
                            }
                            updateUiStateIfChanged {
                                it.copy(
                                    isLoading = false,
                                    error = result.message,
                                    isDirectAutoPlayFlow = false,
                                    showDirectAutoPlayOverlay = false,
                                    directAutoPlayMessage = null
                                )
                            }
                        }
                        NetworkResult.Loading -> {
                            updateUiStateIfChanged {
                                it.copy(
                                    isLoading = forceRefresh || it.allStreams.isEmpty(),
                                    showDirectAutoPlayOverlay = if (directAutoPlayFlowEnabledForSession) {
                                        true
                                    } else {
                                        it.showDirectAutoPlayOverlay
                                    }
                                )
                            }
                        }
                    }
                }
                val cutShort = com.nuvio.tv.core.stream.StreamPrefetchCache.capHitFor(
                    contentType, videoId, season, episode
                )
                if (!cutShort) usenetAnswered.value = true else noteUsenet(lastSuccessData)
                // A prefetch cut short at its cap can end before Usenet answered; the timeout below picks then.
                heldAtEnd = !autoSelectTriggered && cutShort && holdingForUsenet()
                // All addons finished — run auto-select if not yet triggered
                if (!autoSelectTriggered && !heldAtEnd) {
                    autoSelectTriggered = true
                    lastSuccessData?.let { applySuccess(it, isAllLoaded = true) }
                }
                // If this collect's pool was cut short by the prefetch
                // completion cap (capHit) and chips are still loading, the missing
                // sources are alive in the session, not dead. Fill the manual list
                // from the session in the background WITHOUT gating auto-select
                // (already resolved above), then mark ERROR only for genuinely dead
                // addons. Non-capHit / fully-loaded collects mark immediately.
                // Detached on viewModelScope so it never defers
                // streamLoadCompleted; cancelled at the next loadStreams.
                val hasLoadingChips = _uiState.value.sourceChips.any {
                    it.status == SourceChipStatus.LOADING
                }
                if (hasLoadingChips && cutShort) {
                    sessionFillJob?.cancel()
                    sessionFillJob = viewModelScope.launch {
                        var filled: List<AddonStreams>? = null
                        streamRepository.getStreamsFromAllAddons(
                            contentType, videoId, season, episode
                        ).collect { fillResult ->
                            if (fillResult is NetworkResult.Success) {
                                filled = fillResult.data
                                if (heldAtEnd && !autoSelectTriggered) lastSuccessData = fillResult.data
                                noteUsenet(fillResult.data)
                                applySuccess(fillResult.data, isAllLoaded = false)
                            }
                        }
                        usenetAnswered.value = true
                        filled?.let { handOverToPlayer(it) }
                        markRemainingSourceChipsAsError()
                        copyListReady()
                    }
                } else {
                    // A reused list the search before Play made without a failing add-on: that add-on is asked
                    // now, behind the list, so the pick above never waits for it.
                    val reused = lastSuccessData
                    val skipped = if (reused == null || forceRefresh) emptyList() else {
                        com.nuvio.tv.core.stream.StreamPrefetchCache.skippedFor(contentType, videoId, season, episode)
                            .filter { addon -> reused.none { it.addonName == addon.name } }
                    }
                    if (reused != null && skipped.isNotEmpty()) {
                        sessionFillJob?.cancel()
                        sessionFillJob = viewModelScope.launch {
                            var filled: List<AddonStreams> = reused
                            com.nuvio.tv.core.stream.StreamPrefetchCache.fillSkipped(
                                streamRepository, reused, skipped, contentType, videoId, season, episode
                            ).collect { merged ->
                                filled = merged
                                applySuccess(merged, isAllLoaded = false)
                            }
                            if (!cutShort && !listFailed) handOverToPlayer(filled)
                            markRemainingSourceChipsAsError()
                            copyListReady()
                        }
                    } else {
                        if (!cutShort && !listFailed) lastSuccessData?.let { handOverToPlayer(it) }
                        markRemainingSourceChipsAsError()
                    }
                }
                if (pickForMe && !(hasLoadingChips && cutShort) && _uiState.value.allStreams.isEmpty() &&
                    scoutMixSession.noSources(contentId, videoId)
                ) {
                    _mixHasNoSources.value = true
                }
                if (directAutoPlayFlowEnabledForSession && !resolvedAutoPlayTarget && !heldAtEnd) {
                    directAutoPlayFlowEnabledForSession = false
                    // All addons finished with no instant stream to auto-play: drop the loader and
                    // reveal the manual picker now instead of holding until the hard timeout. Clear
                    // isLoading too, so an empty result set doesn't leave the screen stuck loading.
                    updateUiStateIfChanged {
                        it.copy(
                            isLoading = false,
                            isDirectAutoPlayFlow = false,
                            showDirectAutoPlayOverlay = false,
                            directAutoPlayMessage = null
                        )
                    }
                    externalPlaybackTracker.releaseAutoNextOverlay(forceRelease = true)
                }
                copyListReady()
                lateServerJob?.cancel()
                lateServerJob = viewModelScope.launch {
                    sessionFillJob?.join()
                    streamRepository.lateServerStreams(contentType, videoId, season, episode).collect { late ->
                        val shown = _uiState.value.addonStreams
                        val missing = lateGroupsMissingFrom(shown.mapTo(HashSet()) { it.addonName }, late)
                        lateServers = late
                        if (missing.isNotEmpty()) applySuccess(shown, isAllLoaded = false, mayPick = false)
                    }
                }
            }

            // Timeout semantics:
            // - 0 (instant): timeoutElapsed immediately, first addon response
            //   triggers auto-select; if no match -> dismiss overlay at once.
            // - 1-30s (bounded): wait the configured delay, then auto-select
            //   from whatever streams arrived; if no match -> dismiss overlay.
            // - unlimited: check each addon response as it arrives; if a match
            //   is found use it immediately; otherwise keep waiting until all
            //   addons finish or the hard timeout (60s) forces a fallback.
            val timeoutMs = playerSettings.streamAutoPlayTimeoutSeconds * 1_000L
            if (PlayerSettings.isBoundedTimeout(playerSettings.streamAutoPlayTimeoutSeconds)) {
                delay(timeoutMs)
            }
            awaitUsenet()
            timeoutElapsed = true
            val directDebridLoadedByTimeout = !directDebridAvailable ||
                lastSuccessData?.any { it.addonName in directDebridSourceNames } == true
            if (!autoSelectTriggered && lastSuccessData != null && directDebridLoadedByTimeout) {
                applySuccess(lastSuccessData, isAllLoaded = true)
                if (resolvedAutoPlayTarget) {
                    autoSelectTriggered = true
                }
            }
            if (heldAtEnd && !autoSelectTriggered) {
                autoSelectTriggered = true
                if (directAutoPlayFlowEnabledForSession && !resolvedAutoPlayTarget) {
                    directAutoPlayFlowEnabledForSession = false
                    updateUiStateIfChanged {
                        it.copy(
                            isLoading = false,
                            isDirectAutoPlayFlow = false,
                            showDirectAutoPlayOverlay = false,
                            directAutoPlayMessage = null
                        )
                    }
                    externalPlaybackTracker.releaseAutoNextOverlay(forceRelease = true)
                }
            }

            // For instant/bounded timeout: if streams arrived but no auto-play
            // target was resolved, tear down the overlay immediately so the
            // user sees the stream picker.
            // For unlimited: keep the overlay — we continue checking as more
            // addons respond until the hard timeout below.
            if (directFlowActive && !resolvedAutoPlayTarget && lastSuccessData != null && !isUnlimitedTimeout) {
                // If torrents are still pending cache check, the next emission
                // will carry the result — don't tear down yet.
                val hasCheckingTorrents = lastSuccessData?.any { group ->
                    group.streams.any { s ->
                        s.isTorrent() && s.debridCacheStatus?.state == com.nuvio.tv.domain.model.StreamDebridCacheState.CHECKING
                    }
                } == true
                if (!hasCheckingTorrents) {
                    autoPlayHandledForSession = true
                    directAutoPlayFlowEnabledForSession = false
                    updateUiStateIfChanged {
                        it.copy(
                            isDirectAutoPlayFlow = false,
                            showDirectAutoPlayOverlay = false,
                            directAutoPlayMessage = null
                        )
                    }
                }
            }

            // Hard wall-clock fallback: if the upstream stream flow never terminates
            // (e.g. a scraper hangs and keeps the plugin channelFlow open), the direct
            // autoplay overlay would otherwise stay visible indefinitely. Force a
            // teardown so the user lands in the manual stream list with whatever
            // results have already arrived.
            if (directFlowActive) {
                delay(DIRECT_AUTOPLAY_HARD_TIMEOUT_MS)
                // A resolved target that never actually started playback (e.g. a dead
                // Reuse Last Link) leaves the loader up, since every earlier teardown is
                // gated on !resolvedAutoPlayTarget. Only stuck if still foregrounded: a
                // healthy external launch backgrounds us and keeps the VM alive behind
                // the player for the whole episode.
                val hasResolvedOverlay = resolvedAutoPlayTarget &&
                    (_uiState.value.showDirectAutoPlayOverlay || _uiState.value.externalPlayerOverlayVisible)
                if (hasResolvedOverlay) {
                    DirectAutoPlayWatchdogPolicy.awaitForeground(hostInForeground)
                }
                val phantomStuck = DirectAutoPlayWatchdogPolicy.shouldTearDownResolvedTarget(
                    resolvedAutoPlayTarget = resolvedAutoPlayTarget,
                    hostInForeground = hostInForeground.value,
                    showDirectAutoPlayOverlay = _uiState.value.showDirectAutoPlayOverlay,
                    externalPlayerOverlayVisible = _uiState.value.externalPlayerOverlayVisible
                )
                if ((directAutoPlayFlowEnabledForSession && !resolvedAutoPlayTarget) || phantomStuck) {
                    Log.w(TAG, "Direct autoplay hard timeout reached; falling back to manual selection")
                    lastSuccessData?.let {
                        if (!autoSelectTriggered) {
                            autoSelectTriggered = true
                            applySuccess(it, isAllLoaded = true)
                        }
                    }
                    if (!resolvedAutoPlayTarget || phantomStuck) {
                        directAutoPlayFlowEnabledForSession = false
                        updateUiStateIfChanged {
                            it.copy(
                                isLoading = false,
                                isDirectAutoPlayFlow = false,
                                showDirectAutoPlayOverlay = false,
                                externalPlayerOverlayVisible = false,
                                autoPlayPlaybackInfo = null,
                                directAutoPlayMessage = null
                            )
                        }
                        externalPlaybackTracker.releaseAutoNextOverlay(forceRelease = true)
                        streamLoadInner.cancel()
                        markRemainingSourceChipsAsError()
                    }
                }
            }
            // Wait for the inner collection to actually finish before
            // marking the load as completed.  Without this join the outer
            // coroutine races past the timeout/hard-timeout blocks and
            // sets streamLoadCompleted = true while addons are still
            // being fetched — which makes OnResume think there is nothing
            // left to do when the user returns from the player.
            streamLoadInner.join()
            // Only mark completed if the coroutine was NOT cancelled.
            // ensureActive() throws CancellationException if the scope
            // was cancelled (e.g. user selected a stream and navigated
            // to the player), preventing a false "completed" flag that
            // would block resumption on return.
            ensureActive()
            streamLoadCompleted = true
            copyListReady()
        }
    }

    /** The list in the order it is shown, so the stream taken as the one that plays is the top one on screen. */
    private fun copyListReady() {
        copyPrePick.listReady(viewModelScope, ::shownOrder, ::copyListShown) {
            playerSettingsDataStore.playerSettings.first()
        }
    }

    /** The finished list, or what came before an automatic pick, for the player opened from this screen ([StreamListHandOver]). */
    private fun handOverToPlayer(streams: List<AddonStreams>, partial: Boolean = false) {
        StreamListHandOver.shared.put(
            com.nuvio.tv.core.stream.StreamPrefetchCache.keyOf(contentType, videoId, season, episode),
            streams,
            SystemClock.elapsedRealtime(),
            partial
        )
    }

    /** The saved order, without this visit's sort or filter: the pre-pick follows what auto play would take. */
    private fun shownOrder(): List<Stream> {
        val all = _uiState.value.allStreams
        if (all.isEmpty()) return all
        val rules = currentListRules()
        val sort = StreamRanking.effectiveSort(rules, null)
        // Never ranks here (this runs on the main thread): until the ranking catches up, the order the links came in.
        val base = baseRanking?.takeIf { it.rules.version == rules.version && it.covers(all) }
            ?: return if (sort == ListSort.SOURCE_ORDER) groupStreamsByProvider(all) else all
        return base.cut(all, emptyMap(), sort, ::groupStreamsByProvider).streams
    }

    /** The source list is up for the user to pick from: no automatic pick, no watch party pick, the app in front. */
    private fun copyListShown(): Boolean {
        val ui = _uiState.value
        return partyHostMedia == null && hostInForeground.value && !ui.isLoading && ui.allStreams.isNotEmpty() &&
            !ui.isDirectAutoPlayFlow && !ui.showDirectAutoPlayOverlay && !ui.externalPlayerOverlayVisible &&
            ui.autoPlayStream == null && ui.autoPlayPlaybackInfo == null
    }

    private fun shouldAttemptEmbeddedMetaStreamLookup(): Boolean {
        if (serverStreams.isNativeRequest(videoId)) return false
        val metaId = contentId?.takeIf { it.isNotBlank() } ?: return false
        if (contentType.isBlank()) return false
        if (metaRepository.getCachedMeta(contentType, metaId)?.videos?.any {
                it.id == videoId && it.streams.isNotEmpty()
            } == true) return true
        if (contentType.equals("other", ignoreCase = true)) return true

        val canonicalVideoMetaId = videoId.substringBefore(":")
        return !metaId.equals(canonicalVideoMetaId, ignoreCase = true)
    }

    private suspend fun updateSourceChipsForFetchStart(
        installedAddons: List<com.nuvio.tv.domain.model.Addon>,
        directDebridSourceNames: List<String>,
        serverSourceNames: List<String>,
        includePlugins: Boolean,
        alreadySucceededNames: Set<String> = emptySet()
    ) {
        val addonNames = installedAddons
            .filter { it.supportsStreamResourceForChip(contentType) }
            .map { it.displayName }

        val pluginNames = try {
            if (includePlugins && pluginManager.pluginsEnabled.first()) {
                val groupByRepository = pluginManager.groupStreamsByRepository.first()
                val scrapers = pluginManager.enabledScrapers.first()
                    .filter { it.supportsType(contentType) }
                if (groupByRepository) {
                    val repositoriesById = pluginManager.repositories.first().associateBy { it.id }
                    scrapers
                        .map { scraper ->
                            repositoriesById[scraper.repositoryId]?.name?.takeIf { it.isNotBlank() } ?: scraper.name
                        }
                        .distinct()
                } else {
                    scrapers
                        .map { it.name }
                        .distinct()
                }
            } else {
                emptyList()
            }
        } catch (_: Exception) {
            emptyList()
        }

        val orderedNames = (serverSourceNames + directDebridSourceNames + addonNames + pluginNames).distinct()
        if (orderedNames.isEmpty()) {
            updateUiStateIfChanged { it.copy(sourceChips = emptyList()) }
            return
        }

        updateUiStateIfChanged { state ->
            state.copy(
                sourceChips = orderedNames.map { name ->
                    if (name in alreadySucceededNames) {
                        SourceChipItem(name = name, status = SourceChipStatus.SUCCESS)
                    } else {
                        SourceChipItem(name = name, status = SourceChipStatus.LOADING)
                    }
                }
            )
        }
    }

    private fun updateSourceChipsForEmbedded(name: String) {
        updateUiStateIfChanged { state ->
            val chips = if (state.sourceChips.any { it.name == name }) {
                state.sourceChips.map { chip ->
                    if (chip.name == name) chip.copy(status = SourceChipStatus.SUCCESS) else chip
                }
            } else {
                listOf(SourceChipItem(name = name, status = SourceChipStatus.SUCCESS))
            }
            state.copy(sourceChips = chips)
        }
    }

    private fun mergeSourceChipStatuses(
        existing: List<SourceChipItem>,
        succeededNames: List<String>
    ): List<SourceChipItem> {
        if (existing.isEmpty()) {
            return succeededNames.distinct().map { name ->
                SourceChipItem(name = name, status = SourceChipStatus.SUCCESS)
            }
        }

        val successSet = succeededNames.toSet()
        val updated = existing.filter { it.status != SourceChipStatus.SUCCESS || it.name in successSet }
            .map { chip -> if (chip.name in successSet) chip.copy(status = SourceChipStatus.SUCCESS) else chip }
            .toMutableList()

        val knownNames = updated.map { it.name }.toSet()
        succeededNames.forEach { name ->
            if (name !in knownNames) {
                updated += SourceChipItem(name = name, status = SourceChipStatus.SUCCESS)
            }
        }
        return updated
    }

    private fun markRemainingSourceChipsAsError() {
        var markedAnyError = false
        updateUiStateIfChanged { state ->
            val hasPending = state.sourceChips.any { it.status == SourceChipStatus.LOADING }
            if (!hasPending) return@updateUiStateIfChanged state
            markedAnyError = true
            state.copy(
                sourceChips = state.sourceChips.map { chip ->
                    if (chip.status == SourceChipStatus.LOADING) {
                        chip.copy(status = SourceChipStatus.ERROR)
                    } else {
                        chip
                    }
                }
            )
        }
        if (markedAnyError) {
            scheduleErrorChipRemoval()
        }
    }

    private fun scheduleErrorChipRemoval() {
        sourceChipErrorDismissJob?.cancel()
        sourceChipErrorDismissJob = viewModelScope.launch {
            delay(1600L)
            updateUiStateIfChanged { state ->
                val remaining = state.sourceChips.filterNot { it.status == SourceChipStatus.ERROR }
                if (remaining.size == state.sourceChips.size) state else state.copy(sourceChips = remaining)
            }
        }
    }

    private fun com.nuvio.tv.domain.model.Addon.supportsStreamResourceForChip(type: String): Boolean {
        return resources.any { resource ->
            resource.name == "stream" &&
                (resource.types.isEmpty() || resource.types.any { it.equals(type, ignoreCase = true) }) &&
                run {
                    val prefixes = resource.idPrefixes?.takeIf { it.isNotEmpty() }
                        ?: idPrefixes.takeIf { it.isNotEmpty() }
                    prefixes == null || prefixes.any { prefix -> videoId.startsWith(prefix) }
                }
        }
    }

    private suspend fun getEmbeddedStreamsFromMeta(): AddonStreams? {
        val metaId = contentId?.takeIf { it.isNotBlank() } ?: return null
        val cached = metaRepository.getCachedMeta(contentType, metaId)
            ?.takeIf { meta -> meta.videos.any { it.id == videoId && it.streams.isNotEmpty() } }
        val meta = cached ?: run {
            val result = metaRepository.getMetaFromAllAddons(type = contentType, id = metaId)
                .first { it !is NetworkResult.Loading }
            (result as? NetworkResult.Success)?.data
        } ?: return null
        val video = meta.videos.firstOrNull { it.id == videoId } ?: return null
        if (video.streams.isEmpty()) return null

        val streams = video.streams.map { stream ->
            stream.copy(
                name = stream.name ?: stream.title ?: stream.description ?: embeddedStreamFallbackName,
                addonName = embeddedStreamGroupName,
                addonLogo = null
            )
        }

        return AddonStreams(
            addonName = embeddedStreamGroupName,
            addonLogo = null,
            streams = streams
        )
    }

    private fun loadMissingMetaDetailsIfNeeded() {
        val requiresMetadataLookup = genres.isNullOrBlank() || year.isNullOrBlank() || runtime == null
        val metaId = contentId ?: videoId.substringBefore(":")
        if (metaId.isBlank() || contentType.isBlank()) return

        viewModelScope.launch {
            val result = metaRepository.getMetaFromAllAddons(type = contentType, id = metaId)
                .first { it !is NetworkResult.Loading }

            if (result !is NetworkResult.Success) return@launch

            val meta = result.data
            playbackMetaVideos = meta.videos
            // The list may have been ranked before the episode dates were known.
            val listed = _uiState.value.allStreams
            if (listed.isNotEmpty() && airingSeason() != rankedAiringSeason) scheduleRanking(listed)
            if (!requiresMetadataLookup) return@launch
            val metaGenres = meta.genres.takeIf { it.isNotEmpty() }
                ?.joinToString(" • ") { localizedGenreLabel(context, it) }
            val metaYear = meta.releaseInfo
                ?.substringBefore("-")
                ?.takeIf { it.isNotBlank() }
            val metaRuntime = TitleKind.lengthMinutes(meta, season, episode)

            _uiState.update { state ->
                val posterValue = state.poster ?: meta.poster
                val backdropValue = state.backdrop ?: meta.backdropUrl
                val logoValue = state.logo ?: meta.logo
                val genresValue = state.genres?.takeIf { it.isNotBlank() } ?: metaGenres
                val yearValue = state.year?.takeIf { it.isNotBlank() } ?: metaYear
                val runtimeValue = state.runtime ?: metaRuntime
                if (state.poster == posterValue &&
                    state.backdrop == backdropValue &&
                    state.logo == logoValue &&
                    state.genres == genresValue &&
                    state.year == yearValue &&
                    state.runtime == runtimeValue
                ) {
                    state
                } else {
                    state.copy(
                        poster = posterValue,
                        backdrop = backdropValue,
                        logo = logoValue,
                        genres = genresValue,
                        year = yearValue,
                        runtime = runtimeValue
                    )
                }
            }
            // The same for the length: without it the list can't tell what fits the speed.
            val shown = _uiState.value.allStreams
            if (shown.isNotEmpty() && runtimeMs() != rankedRuntimeMs) scheduleRanking(shown)
        }
    }

    private suspend fun arrangeUsenetOutcomes(unplayable: com.nuvio.tv.core.usenet.UnplayableReleases) {
        val availableFirst = runCatching { usenetSourceSettings.read().availableFirst }.getOrDefault(false)
        fun arranged(shown: List<AddonStreams>) = com.nuvio.tv.core.usenet.BuiltInUsenetService.arrangeOutcomes(
            shown, unplayable::contains, unplayable::played, availableFirst, unplayable::sibling)
        // Each release is looked up by several digests: worked out off the main thread for the list on screen.
        val shown = _uiState.value.addonStreams
        val prepared = kotlinx.coroutines.withContext(Dispatchers.Default) { arranged(shown) }
        val before = _uiState.value.allStreams.map { it.badgeMergeKey() }
        updateUiStateIfChanged { state ->
            val groups = if (state.addonStreams === shown) prepared else arranged(state.addonStreams)
            if (groups == state.addonStreams) return@updateUiStateIfChanged state
            val allStreams = groups.flattenInSearchOrder()
            state.copy(addonStreams = groups, allStreams = allStreams).withCut(viewOf(allStreams, state.selectedAddonFilter))
        }
        // A release that failed moved down, and the ranking starts from that order.
        val after = _uiState.value.allStreams
        if (after.map { it.badgeMergeKey() } != before) scheduleRanking(after)
    }

    private fun filterByAddon(addonName: String?) {
        streamFilterExpandJob?.cancel()
        updateUiStateIfChanged { state ->
            if (state.selectedAddonFilter == addonName) {
                return@updateUiStateIfChanged state
            }
            val cut = viewOf(state.allStreams, addonName)
            val fullFiltered = cut.streams
            streamFilterFullList = fullFiltered
            val paginatedStreams = if (fullFiltered.size > STREAM_FILTER_PAGE_SIZE) {
                fullFiltered.subList(0, STREAM_FILTER_PAGE_SIZE)
            } else {
                fullFiltered
            }
            state.copy(
                selectedAddonFilter = addonName,
                filteredStreams = paginatedStreams,
                listView = cut.view
            )
        }
    }

    /** Today's settings as a rule set until the Stream choice page saves a style. */
    private fun currentListRules(): StreamRules {
        val base = streamRulesSource.nowFor(titleRef())
        return listInputs?.let { AutoPlaySelection.rulesFor(it, latestDebridStreamPreferences, base) }
            ?: AutoPlaySelection.rulesFor(com.nuvio.tv.core.streamrules.AutoPlayRules(listSort = listSort), latestDebridStreamPreferences, base)
    }

    private fun titleRef() = com.nuvio.tv.core.streamrules.TitleRef.of(
        contentType, contentId, videoId, season, episode, genresOf(_uiState.value.genres ?: genres), contentLanguage
    )

    private fun runtimeMs(): Long? {
        val known = _uiState.value.runtime?.takeIf { it > 0 }
            ?: TitleKind.lengthMinutes(metaRepository.getCachedMeta(contentType, contentId ?: videoId.substringBefore(":")), season, episode)
        return TitleKind.lengthMs(known)
    }

    /** Cards of the first links, for the moment before the ranking brings every row its own. */
    @Volatile private var firstCards: Map<String, SourceCard> = emptyMap()

    private suspend fun readFirstCards(all: List<Stream>) {
        val wanted = ranking == null && !streamRulesSource.now().plainList && streamBadgeSettings.first().showsTidyCards
        firstCards = if (!wanted) emptyMap() else withContext(Dispatchers.Default) {
            (all.take(FIRST_CARDS) + groupStreamsByProvider(all).take(FIRST_CARDS)).distinct()
                .mapNotNull { stream -> SourceCard.of(stream, com.nuvio.tv.core.streamrules.StreamReader.read(stream))?.let { stream.badgeMergeKey() to it } }.toMap()
        }
    }

    private fun unrankedRow(stream: Stream) =
        StreamRowInfo(Tier.OTHER, emptyList(), card = if (firstCards.isEmpty()) null else firstCards[stream.badgeMergeKey()])

    private fun currentRanking(rules: StreamRules): StreamRanking? =
        ranking?.takeIf { it.rules.version == rules.version && it.sortOverride == sortOverride }

    private fun StreamScreenUiState.withCut(cut: StreamRanking.Cut): StreamScreenUiState {
        val full = cut.streams
        streamFilterFullList = full
        val pageEnd = filteredStreams.size
            .coerceAtLeast(STREAM_FILTER_PAGE_SIZE.coerceAtMost(full.size))
            .coerceAtMost(full.size)
        return copy(filteredStreams = if (pageEnd >= full.size) full else full.subList(0, pageEnd), listView = cut.view)
    }

    /**
     * The links of one view (All, or one source), cut from one ranking of every link worked out off the main thread.
     * Links that arrived after it go last until it catches up.
     */
    private fun viewOf(all: List<Stream>, addonName: String?): StreamRanking.Cut {
        val chosen = if (addonName == null) all else all.filter { it.addonGroupName == addonName }
        val rules = currentListRules()
        val sort = StreamRanking.effectiveSort(rules, sortOverride)
        // A list ranked before SeaDex answered stays up until the new ranking is in.
        val current = currentRanking(rules) ?: ranking?.takeIf {
            it.sortOverride == sortOverride && it.rules.copy(best = rules.best).version == rules.version
        }
        if (all.isNotEmpty() && (current == null || !current.covers(all) || current.rules.version != rules.version)) scheduleRanking(all)
        if (current == null) {
            val ordered = if (sort == ListSort.SOURCE_ORDER) groupStreamsByProvider(chosen) else chosen
            return StreamRanking.Cut(ordered, StreamListView(
                rows = ordered.map(::unrankedRow),
                total = ordered.size, sort = sort, sortChanged = sortOverride != null,
                addonOrder = sort == ListSort.SOURCE_ORDER,
                filters = visitFilters.filterValues { it != FilterState.SHOW }, ranked = false, style = rules.style, plain = rules.plainList,
                names = visitNames
            ))
        }
        return current.cut(chosen, visitFilters, sort, ::groupStreamsByProvider, expanded = shownMore, capPairs = true, grouped = true, names = visitNames)
    }

    private fun scheduleRanking(all: List<Stream>) {
        synchronized(listOrderLock) {
            listOrderJob?.cancel()
            val override = sortOverride
            val rules = currentListRules()
            val runtime = runtimeMs()
            val anime = animeTitle()
            val airing = airingSeason()
            rankedAiringSeason = airing
            rankedRuntimeMs = runtime
            listOrderJob = viewModelScope.launch(Dispatchers.Default) {
                val next = StreamRanking.rank(all, rules, override, runtime, ::groupStreamsByProvider, contentLanguage, anime, airing) { it.badgeMergeKey() }
                ensureActive()
                if (override != sortOverride || rules.version != currentListRules().version) return@launch
                ranking = next
                if (override == null) {
                    baseRanking = next
                    StreamCardLongPress.onRanked?.invoke(next.ranked)
                }
                recut(next)
            }
        }
    }

    private fun recut(expected: StreamRanking? = null) {
        updateUiStateIfChanged { state ->
            if (expected != null && !expected.covers(state.allStreams)) return@updateUiStateIfChanged state
            state.withCut(viewOf(state.allStreams, state.selectedAddonFilter))
        }
    }

    /** This visit only: auto play and the prefetch keep the saved rules. */
    fun setListSort(sort: ListSort) {
        val rules = currentListRules()
        val next = sort.takeIf { it != StreamRanking.effectiveSort(rules, null) }
        if (next == sortOverride) return
        sortOverride = next
        shownMore = emptySet()
        val all = _uiState.value.allStreams
        if (all.isEmpty()) recut() else scheduleRanking(all)
    }

    /** This visit only: the rest of a heading's links, beyond the few of each resolution and kind of release. */
    fun showMore(tier: Tier) {
        if (tier in shownMore) return
        shownMore = shownMore + tier
        recut()
    }

    fun cycleFilter(key: FilterKey) {
        val next = (visitFilters[key] ?: FilterState.SHOW).next()
        visitFilters = if (next == FilterState.SHOW) visitFilters - key else visitFilters + (key to next)
        recut()
    }

    fun clearFilters() {
        if (visitFilters.isEmpty() && visitNames == NameFilter()) return
        wordJob?.cancel()
        visitFilters = emptyMap()
        visitNames = NameFilter()
        recut()
    }

    fun cycleReleaseGroup(key: String) {
        visitNames = visitNames.cycle(key)
        recut()
    }

    fun clearReleaseGroups() {
        visitNames = visitNames.copy(groups = emptyMap())
        recut()
    }

    /** The texts are read off the main thread, once the viewer stops typing for a moment. */
    fun findWord(word: String) {
        if (word == visitNames.word) return
        visitNames = visitNames.copy(word = word)
        wordJob?.cancel()
        wordJob = viewModelScope.launch(Dispatchers.Default) {
            delay(FIND_WORD_AFTER_MS)
            recut()
        }
    }

    val wordsUsedBefore: Flow<List<String>> = filterWords.words

    fun rememberWord(word: String) {
        viewModelScope.launch { runCatching { filterWords.remember(word) } }
    }

    fun expandFilteredStreamsIfNeeded() {
        val current = _uiState.value.filteredStreams
        val full = streamFilterFullList
        if (current.size >= full.size) return
        val nextEnd = (current.size + STREAM_FILTER_PAGE_SIZE).coerceAtMost(full.size)
        updateUiStateIfChanged {
            it.copy(filteredStreams = full.subList(0, nextEnd))
        }
    }

    suspend fun prewarmSelectedPlayback(playbackInfo: StreamPlaybackInfo) {
        if (playbackInfo.isServerStream) return
        com.nuvio.tv.ui.screens.player.SlowStartServer.noteStream(
            playbackInfo.url, playbackInfo.streamName, playbackInfo.streamDescription, playbackInfo.addonName
        )
        com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking.prewarmSelectedPlayback(
            playbackInfo.url, playbackInfo.headers
        )
    }

    private var streamResolutionJob: Job? = null
    private var usenetPlayerLaunchJob: Job? = null
    private val pendingUsenetPlayback = com.nuvio.tv.core.usenet.PendingUsenetPlayback { url ->
        com.nuvio.tv.core.player.StreamFallbackHandoff.take(streamCacheKey, playbackProfileId, url)
        com.nuvio.tv.core.usenet.UsenetSidecar.peek()?.release(url)
    }

    fun abandonPendingUsenetPlayback() = pendingUsenetPlayback.release()

    /** A media server session opened here that no player has taken over yet. */
    private var pendingServerUrl: String? = null

    fun abandonPendingServerPlayback() {
        pendingServerUrl?.let(serverPlayback::stop)
        pendingServerUrl = null
    }

    suspend fun resolveStreamForPlayback(stream: Stream, progressPercent: Double = 0.0): StreamPlaybackInfo? {
        usenetPlayerLaunchJob?.cancel()
        usenetPlayerLaunchJob = null
        abandonPendingUsenetPlayback()
        // The pre-play question belongs to choosing a source: asked before any resolve puts a loading cover on screen.
        if (!stream.isExternal() && stream.serverTarget == null) {
            preparePlaybackForStream(progressPercent)
        }
        playedFallbackSource = null
        if (stream.isUsenet()) return resolveUsenetForPlayback(stream)
        streamResolutionJob?.cancel()
        streamResolutionJob = null
        return resolveStreamForPlayback(stream, triedKeys = emptySet())
    }

    /** Opens a Usenet release in the engine, moving down the Usenet entries below it when that fallback is on. */
    private suspend fun resolveUsenetForPlayback(stream: Stream): StreamPlaybackInfo? {
        val selectionJob = kotlinx.coroutines.currentCoroutineContext()[Job]
        if (streamResolutionJob !== selectionJob) streamResolutionJob?.cancel()
        streamResolutionJob = selectionJob
        val session = com.nuvio.tv.core.player.StreamFallbackSession(
            stream, _uiState.value.filteredStreams.ifEmpty { _uiState.value.allStreams },
            maxAttempts = com.nuvio.tv.core.usenet.UsenetSettings.read(context).fallbackMaxAttempts,
            isEnabled = { com.nuvio.tv.core.usenet.UsenetSettings.read(context).fallbackEnabled },
            isUnplayable = { com.nuvio.tv.core.usenet.UnplayableReleases.get(context).contains(it) },
            messages = com.nuvio.tv.core.player.streamFallbackMessages(context),
            isInstant = { copy, copySeason, copyEpisode ->
                com.nuvio.tv.core.player.StreamQualityRank.startsAtOnce(copy) &&
                    com.nuvio.tv.ui.screens.player.SourceFailoverSelection.isAutoFailoverPlayable(copy, copySeason, copyEpisode)
            },
            manual = !_uiState.value.isDirectAutoPlayFlow,
            season = season,
            episode = episode,
            preferences = latestDebridStreamPreferences
        )
        var candidate: Stream? = stream
        var pendingResolutionError: String? = null
        try {
            while (candidate != null) {
                val selectedCandidate = candidate
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val result = try {
                    session.prepareCandidate(selectedCandidate) {
                        openUsenetStream(selectedCandidate, session.attempts, session.lastFailureReason)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    pendingResolutionError = error.message ?: context.getString(R.string.usenet_failed)
                    null
                }
                if (result != null) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (session.attempts > 0 && !session.enabled) break
                    session.resolved(selectedCandidate.copy(url = result.url, nzbUrl = null, servers = null))
                    com.nuvio.tv.core.player.StreamFallbackHandoff.put(
                        streamCacheKey, playbackProfileId, result.url, session
                    )
                    releaseResolveOverlay()
                    return result
                }
                session.instantInstead()?.let { copy ->
                    return resolveStreamForPlayback(copy, triedKeys = emptySet())?.also { playedFallbackSource = copy }
                }
                candidate = session.next()
            }
        } finally {
            if (streamResolutionJob === selectionJob) streamResolutionJob = null
        }
        showDirectDebridPlaybackError(
            session.failureMessage ?: pendingResolutionError ?: context.getString(R.string.player_stream_fallback_exhausted),
            refreshStreams = false
        )
        return null
    }

    private suspend fun openUsenetStream(stream: Stream, fallbackAttempt: Int, fallbackReason: String?): StreamPlaybackInfo {
        usenetSelectionStarted = true
        val showLoadingStatus = playerSettingsDataStore.playerSettings.first().showPlayerLoadingStatus
        updateUiStateIfChanged {
            it.copy(
                showDirectAutoPlayOverlay = true,
                directAutoPlayMessage = when {
                    fallbackAttempt > 0 -> com.nuvio.tv.core.player.nextStreamMessage(context, fallbackAttempt, fallbackReason)
                    showLoadingStatus -> context.getString(R.string.usenet_opening)
                    else -> null
                },
                playbackErrorMessage = null
            )
        }
        return try {
            val resolved = com.nuvio.tv.core.usenet.UsenetSidecar.get(context).resolve(stream, season, episode, playbackProfileId)
            pendingUsenetPlayback.replace(requireNotNull(resolved.url))
            releaseResolveOverlay()
            // The session link ends with its session: the release itself is kept for reuse.
            getStreamForPlayback(resolved, saveLastLink = false).also { saveUsenetLastLink(stream) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            usenetSelectionStarted = false
            throw e
        }
    }

    private suspend fun resolveStreamForPlayback(stream: Stream, triedKeys: Set<String>): StreamPlaybackInfo? {
        usenetSelectionStarted = true
        com.nuvio.tv.core.usenet.UsenetSidecar.peek()?.let { sidecar ->
            sidecar.cancelPrefetch(usenetPrefetchOwner)
            sidecar.stopIfIdle()
        }
        copyPrePick.picked(stream)
        stream.serverTarget?.let { target -> return prepareServerStream(stream, target) }
        TtffTrace.mark("resolve_start")
        if (stream.youTubeIdToResolve() != null) {
            return resolveYouTubeStreamForPlayback(stream)
        }
        if (!directDebridResolver.shouldResolveToPlayableStream(stream)) {
            Log.d(TAG, "resolveStreamForPlayback: no debrid resolve needed, using direct URL")
            TtffTrace.mark("resolve_skip_direct")
            return getStreamForPlayback(stream)
        }

        Log.d(TAG, "resolveStreamForPlayback: starting debrid resolve for stream=${stream.name} addon=${stream.addonName}")
        val resolveStartMs = System.currentTimeMillis()

        val showLoadingStatus = playerSettingsDataStore.playerSettings.first().showPlayerLoadingStatus
        updateUiStateIfChanged {
            it.copy(
                showDirectAutoPlayOverlay = true,
                directAutoPlayMessage = if (showLoadingStatus) {
                    context.getString(R.string.debrid_resolving_stream)
                } else {
                    null
                },
                playbackErrorMessage = null
            )
        }

        val basePlaybackInfo = getStreamForPlayback(stream)
        val result = directDebridResolver.resolve(stream, season, episode)
        val resolveMs = System.currentTimeMillis() - resolveStartMs
        Log.d(TAG, "resolveStreamForPlayback: debrid resolve completed in ${resolveMs}ms result=${result::class.simpleName}")

        return when (result) {
            is DirectDebridResolveResult.Success -> {
                releaseResolveOverlay()
                cancelStreamsLoad()
                val resolved = basePlaybackInfo.copy(
                    url = result.url,
                    isExternal = false,
                    isTorrent = false,
                    headers = null,
                    filename = result.filename ?: basePlaybackInfo.filename,
                    videoSize = result.videoSize ?: basePlaybackInfo.videoSize
                )
                StreamSidecarSubtitles.set(result.url, stream.subtitles)
                // Save resolved URL to cache for reuse last link
                if (!result.url.isNullOrBlank()) {
                    pendingCacheSaveJob = viewModelScope.launch {
                        streamLinkCacheDataStore.save(
                            contentKey = streamCacheKey,
                            url = result.url,
                            streamName = resolved.streamName,
                            headers = null,
                            filename = resolved.filename,
                            videoHash = resolved.videoHash,
                            videoSize = resolved.videoSize,
                            infoHash = resolved.infoHash,
                            fileIdx = resolved.fileIdx,
                            bingeGroup = resolved.bingeGroup,
                            contentLanguage = contentLanguage,
                            year = year,
                            addonName = resolved.addonName,
                            addonLogo = resolved.addonLogo,
                            streamDescription = resolved.streamDescription
                        )
                    }
                }
                TtffTrace.mark("resolve_done")
                resolved
            }
            DirectDebridResolveResult.MissingApiKey -> {
                showDirectDebridPlaybackError(context.getString(R.string.debrid_missing_api_key), refreshStreams = false)
                null
            }
            DirectDebridResolveResult.NotCached -> {
                val tried = triedKeys + listOfNotNull(SourceFailoverSelection.failoverKey(stream))
                val next = nextCachedSourceAfter(stream, tried)
                if (next != null && tried.size <= MAX_NOT_CACHED_FALLBACKS) {
                    Log.i(TAG, "resolveStreamForPlayback: not cached, trying the next cached source")
                    updateUiStateIfChanged {
                        it.copy(directAutoPlayMessage = context.getString(R.string.debrid_not_cached_trying_next))
                    }
                    resolveFallbackSource(next, tried)
                } else {
                    showDirectDebridPlaybackError(context.getString(R.string.debrid_not_cached), refreshStreams = false)
                    null
                }
            }
            DirectDebridResolveResult.Stale -> {
                val tried = triedKeys + listOfNotNull(SourceFailoverSelection.failoverKey(stream))
                val next = nextCachedSourceAfter(stream, tried)
                if (next != null && tried.size <= MAX_NOT_CACHED_FALLBACKS) {
                    Log.i(TAG, "resolveStreamForPlayback: result expired, trying the next cached source")
                    resolveFallbackSource(next, tried)
                } else {
                    showDirectDebridPlaybackError(context.getString(R.string.debrid_stale_stream), refreshStreams = true)
                    null
                }
            }
            is DirectDebridResolveResult.Busy -> {
                showDirectDebridPlaybackError(context.getString(R.string.debrid_busy, result.httpStatus), refreshStreams = false)
                null
            }
            DirectDebridResolveResult.Error -> {
                showDirectDebridPlaybackError(context.getString(R.string.debrid_resolution_failed), refreshStreams = false)
                null
            }
        }
    }

    private suspend fun resolveYouTubeStreamForPlayback(stream: Stream): StreamPlaybackInfo? {
        Log.d(TAG, "resolveStreamForPlayback: resolving YouTube stream=${stream.name} addon=${stream.addonName}")
        val showLoadingStatus = playerSettingsDataStore.playerSettings.first().showPlayerLoadingStatus
        updateUiStateIfChanged {
            it.copy(
                showDirectAutoPlayOverlay = true,
                directAutoPlayMessage = if (showLoadingStatus) {
                    context.getString(R.string.youtube_resolving_stream)
                } else {
                    null
                },
                playbackErrorMessage = null
            )
        }

        val resolved = youTubeStreamResolver.resolve(stream)
        if (resolved == null) {
            showDirectDebridPlaybackError(context.getString(R.string.youtube_resolution_failed), refreshStreams = false)
            return null
        }
        if (!_uiState.value.isDirectAutoPlayFlow) {
            updateUiStateIfChanged {
                it.copy(
                    showDirectAutoPlayOverlay = false,
                    directAutoPlayMessage = null
                )
            }
        } else {
            updateUiStateIfChanged {
                it.copy(directAutoPlayMessage = null)
            }
        }
        // The resolved URL stops working after a few hours, so it isn't kept for reusing the last link.
        return getStreamForPlayback(resolved, saveLastLink = false)
    }

    private suspend fun prepareServerStream(stream: Stream, target: ServerPlaybackTarget): StreamPlaybackInfo? {
        val showLoadingStatus = playerSettingsDataStore.playerSettings.first().showPlayerLoadingStatus
        updateUiStateIfChanged {
            it.copy(
                showDirectAutoPlayOverlay = true,
                directAutoPlayMessage = if (showLoadingStatus) context.getString(R.string.player_loading_preparing) else null,
                playbackErrorMessage = null
            )
        }
        val session = try {
            serverPlayback.prepare(target)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            updateUiStateIfChanged {
                it.copy(
                    showDirectAutoPlayOverlay = false,
                    directAutoPlayMessage = null,
                    playbackErrorMessage = context.getString(error.serverPlaybackMessageRes())
                )
            }
            return null
        }
        pendingServerUrl = session.url
        updateUiStateIfChanged {
            if (it.isDirectAutoPlayFlow) it.copy(directAutoPlayMessage = null)
            else it.copy(showDirectAutoPlayOverlay = false, directAutoPlayMessage = null)
        }
        val playbackInfo = getStreamForPlayback(stream).copy(
            url = session.url,
            headers = session.headers.takeIf { it.isNotEmpty() },
            isServerStream = true
        )
        StreamSidecarSubtitles.set(session.url, session.subtitles + stream.subtitles)
        return playbackInfo
    }

    fun onPlaybackErrorShown() {
        updateUiStateIfChanged { it.copy(playbackErrorMessage = null) }
    }

    /**
     * Lets a tracker ask its pre-play question while the source is still on screen. This is a read
     * only preparation; the player owns the actual start and the answer is kept for its stop.
     */
    suspend fun preparePlayback(playbackInfo: StreamPlaybackInfo, progressPercent: Double) {
        val item = buildScrobbleItem(playbackInfo) ?: return
        trackingScrobbleCoordinator.preparePlayback(item, progressPercent)
    }

    /**
     * Asks the pre-play question before a debrid resolve can put a resolving overlay on screen.
     * The source metadata is already in the screen's saved state; the resolved URL is irrelevant
     * to whether a rewatch should be offered, and building the item must not cancel stream loads.
     */
    suspend fun preparePlaybackForStream(progressPercent: Double) {
        val item = buildCurrentMediaScrobbleItem() ?: return
        trackingScrobbleCoordinator.preparePlayback(item, progressPercent)
    }

    fun rememberPlayedPlugin(bingeGroup: String?) {
        pluginManager.recordPluginProviderPlay(bingeGroup)
    }

    fun onInternalPlayerLaunching(playbackInfo: StreamPlaybackInfo) {
        pendingUsenetPlayback.handoff(playbackInfo.url)
        if (pendingServerUrl == playbackInfo.url) pendingServerUrl = null
        usenetSelectionStarted = true
        com.nuvio.tv.core.usenet.UsenetSidecar.peek()?.cancelPrefetch(usenetPrefetchOwner)
        streamRepository.setLocalPluginSearchPaused(true)
        updateUiStateIfChanged {
            it.copy(showDirectAutoPlayOverlay = false, directAutoPlayMessage = null)
        }
    }

    /**
     * Returns true if an external player is currently active (launched but not yet returned).
     * Used to keep the overlay visible while external player is on screen.
     */
    fun isExternalPlayerActive(): Boolean = externalPlaybackTracker.isTracking

    fun isExternalPlayerAutoLaunch(): Boolean = externalPlaybackTracker.isAutoLaunch

    /** True when this screen was reached by an auto-next that the user has since aborted, so its
     *  pending auto-launch should be skipped (fall back to the source list). */
    fun isAutoNextContinuationAborted(): Boolean = externalPlaybackTracker.isAutoNextContinuationAborted()

    fun consumeAbortedAutoNextContinuation() = externalPlaybackTracker.consumeAbortedAutoNextContinuation()

    /** Release the MainActivity auto-next loader once this Stream screen has settled. Hides the
     *  overlay only; it must not abort the chain, or a fast settle would suppress the next advance. */
    fun dismissExternalAutoNextOverlay(forceRelease: Boolean = false) {
        externalPlaybackTracker.releaseAutoNextOverlay(forceRelease = forceRelease)
    }

    /** Set to true when external player is launched, reset on stop. */
    private var externalPlayerLaunched = false
    private var externalPlayerLaunchTimeMs = 0L

    // Foreground gate for the stuck-loader timeout; healthy external playback
    // backgrounds us (ON_STOP). True at init since the screen starts visible.
    private val hostInForeground = MutableStateFlow(true)

    fun onHostStopped() {
        usenetPlayerLaunchJob?.cancel()
        usenetPlayerLaunchJob = null
        abandonPendingUsenetPlayback()
        if (streamResolutionJob?.isActive == true) {
            streamResolutionJob?.cancel()
            streamResolutionJob = null
            updateUiStateIfChanged { it.copy(showDirectAutoPlayOverlay = false, directAutoPlayMessage = null) }
        }
        hostInForeground.value = false
        com.nuvio.tv.core.usenet.UsenetSidecar.peek()?.cancelPrefetch(usenetPrefetchOwner)
    }

    private fun prefetchTopUsenet(streams: List<Stream> = _uiState.value.allStreams) {
        if (usenetSelectionStarted || !hostInForeground.value || !usenetSourceSettings.available) return
        streams.firstOrNull { it.isUsenet() }?.let {
            val sidecar = com.nuvio.tv.core.usenet.UsenetSidecar.get(context)
            sidecar.prewarmForSources()
            sidecar.prefetch(usenetPrefetchOwner, it, season, episode, playbackProfileId)
        }
    }
    private var externalOverlayHideJob: kotlinx.coroutines.Job? = null

    fun stopExternalPlayerTracking() {
        if (!externalPlayerLaunched) return
        // Ignore if called during subtitle fetch (MAX_VALUE) or within 500ms of
        // actual player launch — this is a spurious ON_RESUME from DisposableEffect
        // registration, not a real return from external player.
        if (externalPlayerLaunchTimeMs == Long.MAX_VALUE) return
        if (System.currentTimeMillis() - externalPlayerLaunchTimeMs < 500L) return
        externalPlayerLaunched = false
        externalPlayerLaunchTimeMs = 0L
        if (isTorrentStreamStarted) {
            torrentService.stopStream()
            isTorrentStreamStarted = false
        }
        // Like the torrent above: otherwise the engine keeps the session's memory and connections.
        pendingUsenetPlayback.externalPlayerReturned()
        if (com.nuvio.tv.core.player.ZidooPlayerMonitor.isZidooDevice()) {
            externalPlaybackTracker.dismissOverlayOnly()
        } else {
            externalPlaybackTracker.stopTracking()
        }
        streamRepository.setLocalPluginSearchPaused(false)
        updateUiStateIfChanged {
            it.copy(
                showDirectAutoPlayOverlay = false,
                directAutoPlayMessage = null,
                directAutoPlayProgress = null
            )
        }
        // Secondary cover. The primary flash fix is the tracker's auto-next loader (raised in
        // MainActivity.onStart on return); this just keeps the stream-screen loader up ~0.7s so
        // the episode list can't paint underneath during the handoff. On auto-next, navigation
        // replaces this screen first; on a plain exit the cover lingers ~0.7s then the list shows.
        externalOverlayHideJob?.cancel()
        externalOverlayHideJob = viewModelScope.launch {
            kotlinx.coroutines.delay(700L)
            updateUiStateIfChanged { it.copy(externalPlayerOverlayVisible = false) }
        }
    }

    private suspend fun resolveFallbackSource(next: Stream, tried: Set<String>): StreamPlaybackInfo? =
        resolveStreamForPlayback(next, tried)?.also {
            if (playedFallbackSource == null) playedFallbackSource = next
            releaseResolveOverlay()
        }

    /** Takes down what a debrid or Usenet resolve put on screen, keeping the direct auto-play cover itself. */
    private fun releaseResolveOverlay() {
        updateUiStateIfChanged { state ->
            if (state.isDirectAutoPlayFlow) state.copy(directAutoPlayMessage = null)
            else state.copy(showDirectAutoPlayOverlay = false, directAutoPlayMessage = null)
        }
    }

    /** The next entry in the list, after [stream], that is a ready link or a cached debrid source. */
    private fun nextCachedSourceAfter(stream: Stream, tried: Set<String>): Stream? {
        val streams = _uiState.value.filteredStreams
        val index = streams.indexOfFirst { it == stream }.takeIf { it >= 0 }
            ?: SourceFailoverSelection.failoverKey(stream)?.let { key ->
                streams.indexOfFirst { SourceFailoverSelection.failoverKey(it) == key }
            }
            ?: -1
        val startIndex = if (index >= 0) index + 1 else 0
        return streams.drop(startIndex).firstOrNull { candidate ->
            SourceFailoverSelection.isAutoFailoverPlayable(candidate, season, episode) &&
                SourceFailoverSelection.failoverKey(candidate)?.let { it !in tried } == true
        }
    }

    private fun showDirectDebridPlaybackError(message: String, refreshStreams: Boolean) {
        abandonPendingUsenetPlayback()
        directAutoPlayFlowEnabledForSession = false
        updateUiStateIfChanged {
            it.copy(
                isDirectAutoPlayFlow = false,
                showDirectAutoPlayOverlay = false,
                directAutoPlayMessage = null,
                autoPlayStream = null,
                playbackErrorMessage = message
            )
        }
        if (refreshStreams) {
            loadStreams(forceRefresh = true)
        }
    }

    /**
     * Gets the selected stream for playback
     */
    private fun partySharedLinkPlayback(host: com.nuvio.tv.core.party.PartyMedia): StreamPlaybackInfo =
        StreamPlaybackInfo(
            url = host.sharedUrl,
            title = title,
            streamName = host.streamName ?: host.addonName ?: title,
            year = year,
            isExternal = false,
            isTorrent = false,
            infoHash = null,
            ytId = null,
            headers = null,
            contentId = contentId ?: videoId.substringBefore(":"),
            contentType = contentType,
            contentName = contentName ?: title,
            poster = poster,
            backdrop = backdrop,
            logo = logo,
            videoId = videoId,
            season = season,
            episode = episode,
            episodeTitle = episodeName,
            bingeGroup = null,
            profileId = playbackProfileId,
            filename = host.fingerprint.filename,
            videoHash = host.fingerprint.videoHash,
            videoSize = host.fingerprint.sizeBytes,
            contentLanguage = contentLanguage
        )

    fun getStreamForPlayback(stream: Stream, saveLastLink: Boolean = true): StreamPlaybackInfo {
        cancelStreamsLoad()
        val playbackInfo = StreamPlaybackInfo(
            url = stream.getStreamUrl(),
            title = _uiState.value.title,
            streamName = stream.name ?: stream.addonName,
            year = year,
            isExternal = stream.isExternal(),
            isTorrent = stream.isTorrent(),
            infoHash = stream.getEffectiveInfoHash(),
            ytId = stream.ytId,
            headers = stream.behaviorHints?.proxyHeaders?.request,
            contentId = contentId ?: videoId.substringBefore(":"),  // Use explicit contentId or extract from videoId
            contentType = contentType,
            contentName = contentName ?: title,
            poster = poster,
            backdrop = backdrop,
            logo = logo,
            videoId = videoId,
            season = season,
            episode = episode,
            episodeTitle = episodeName,
            bingeGroup = stream.behaviorHints?.bingeGroup,
            profileId = playbackProfileId,
            filename = stream.behaviorHints?.filename,
            videoHash = stream.behaviorHints?.videoHash,
            videoSize = stream.behaviorHints?.videoSize,
            // Already resolved by loadMetadataIfNeeded, including the per-episode
            // case; the route value is only a seed for it.
            runtimeMinutes = _uiState.value.runtime,
            addonName = stream.addonName,
            addonLogo = stream.addonLogo,
            streamDescription = stream.description,
            fileIdx = stream.getEffectiveFileIdx(),
            sources = stream.sources,
            contentLanguage = contentLanguage,
            launchStartedAtMs = TtffTrace.t0ElapsedMsOrNull(),
            audioDelayMs = stream.behaviorHints?.audioDelayMs,
            audioDelayLanguage = stream.behaviorHints?.audioDelayLanguage,
            clearKeys = stream.behaviorHints?.clearKeys,
            streamType = stream.declaredType
        )
        StreamSidecarSubtitles.set(playbackUrlFor(playbackInfo), stream.subtitles)

        val url = playbackInfo.url
        if (saveLastLink && !url.isNullOrBlank() && !playbackInfo.isExternal) {
            pendingCacheSaveJob = viewModelScope.launch {
                streamLinkCacheDataStore.save(
                    contentKey = streamCacheKey,
                    url = url,
                    streamName = playbackInfo.streamName,
                    headers = playbackInfo.headers,
                    filename = playbackInfo.filename,
                    videoHash = playbackInfo.videoHash,
                    videoSize = playbackInfo.videoSize,
                    infoHash = playbackInfo.infoHash,
                    fileIdx = playbackInfo.fileIdx,
                    bingeGroup = playbackInfo.bingeGroup,
                    contentLanguage = contentLanguage,
                    year = year,
                    audioDelayMs = playbackInfo.audioDelayMs,
                    audioDelayLanguage = playbackInfo.audioDelayLanguage,
                    clearKeys = playbackInfo.clearKeys,
                    addonName = playbackInfo.addonName,
                    addonLogo = playbackInfo.addonLogo,
                    streamDescription = playbackInfo.streamDescription
                )
            }
        }
        return playbackInfo
    }

    /** Only built-in releases: their providers are rebuilt from today's settings when reused. */
    private fun saveUsenetLastLink(stream: Stream) {
        val nzbUrl = stream.nzbUrl ?: return
        if (stream.builtInUsenetRank == null) return
        pendingCacheSaveJob = viewModelScope.launch {
            // The link cache is not encrypted: the link is kept without its indexer's API key.
            // Without the sources to find the key in it, the link is not kept at all.
            val sources = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { usenetSourceSettings.read() }.getOrNull()
            } ?: return@launch
            streamLinkCacheDataStore.save(
                contentKey = streamCacheKey,
                url = "",
                streamName = stream.name ?: stream.addonName,
                headers = null,
                videoSize = stream.behaviorHints?.videoSize,
                contentLanguage = contentLanguage,
                year = year,
                nzbUrl = com.nuvio.tv.core.usenet.BuiltInUsenetService.withoutApiKeys(nzbUrl, sources),
                releaseTitle = stream.title,
                publishedAt = stream.publishedAt,
                usenetSeason = stream.usenetSeason,
                usenetEpisode = stream.usenetEpisode
            )
        }
    }

    suspend fun awaitStreamLinkCacheSave() {
        pendingCacheSaveJob?.join()
    }

    private suspend fun persistBingeGroupForPlayback(playbackInfo: StreamPlaybackInfo) {
        val cid = playbackInfo.contentId?.takeIf { it.isNotBlank() } ?: return
        bingeGroupCacheDataStore.replace(cid, playbackInfo.bingeGroup, playbackInfo.filename, playbackInfo.infoHash)
    }

    fun persistBingeGroupForStream(pressed: Stream) {
        val cid = contentId?.takeIf { it.isNotBlank() } ?: return
        val stream = playedFallbackSource ?: pressed
        val bg = stream.behaviorHints?.bingeGroup
        val fn = stream.behaviorHints?.filename
        val ih = stream.infoHash
        viewModelScope.launch {
            bingeGroupCacheDataStore.replace(cid, bg, fn, ih)
        }
    }

    private fun bingeGroupNextFilename(lastFilename: String): String {
        val (lastSeason, lastEpisode) = FilenameEpisodeMatcher.extractSeasonEpisode(lastFilename)
            ?: return lastFilename
        return FilenameEpisodeMatcher.buildNextFilename(
            filename = lastFilename,
            currentSeason = lastSeason,
            currentEpisode = lastEpisode,
            nextSeason = season,
            nextEpisode = episode ?: 0
        ) ?: lastFilename
    }

    /**
     * The binge group's file for this episode: the same release by filename first, then by
     * infohash. Several add-ons can list the same file, so the matches are ranked rather than
     * taken in list order.
     */
    private fun bingeGroupFileMatch(
        streams: List<Stream>,
        bingeGroup: String,
        nextFilename: String?,
        infoHash: String?,
        debridPreferences: com.nuvio.tv.domain.model.DebridStreamPreferences?
    ): Stream? {
        val group = streams.filter { !it.isExternal() && it.behaviorHints?.bingeGroup == bingeGroup }
        if (group.isEmpty()) {
            // A local plugin's group carries per-episode words, so it is matched by its identity tokens.
            val byFilename = nextFilename?.let { name ->
                StreamAutoPlaySelector.selectEarlyBingeGroupMatch(
                    streams.filter { FilenameEpisodeMatcher.matches(it.behaviorHints?.filename, name) },
                    bingeGroup
                )
            }
            return byFilename ?: infoHash?.let { hash ->
                StreamAutoPlaySelector.selectEarlyBingeGroupMatch(
                    streams.filter { it.infoHash?.equals(hash, ignoreCase = true) == true },
                    bingeGroup
                )
            }
        }
        val byFilename = if (nextFilename != null) {
            group.filter { FilenameEpisodeMatcher.matches(it.behaviorHints?.filename, nextFilename) }
        } else emptyList()
        val byInfoHash = if (byFilename.isEmpty() && infoHash != null) {
            group.filter { it.infoHash?.equals(infoHash, ignoreCase = true) == true }
        } else emptyList()
        val matches = byFilename.ifEmpty { byInfoHash }
        if (matches.isEmpty()) return null
        return com.nuvio.tv.core.player.BusyHosts.app.freeFirst(matches) { StreamQualityRank.rank(it, debridPreferences).firstOrNull() }
    }

    override fun onCleared() {
        usenetPlayerLaunchJob?.cancel()
        abandonPendingUsenetPlayback()
        abandonPendingServerPlayback()
        pendingUsenetPlayback.externalPlayerReturned()
        streamResolutionJob?.cancel()
        com.nuvio.tv.core.usenet.UsenetSidecar.peek()?.cancelPrefetch(usenetPrefetchOwner)
        super.onCleared()
        copyPrePick.left()
        if (isTorrentStreamStarted && !externalPlaybackTracker.isOwningTorrentStream) {
            torrentService.stopStream()
            isTorrentStreamStarted = false
        }
        externalOverlayHideJob?.cancel()
        streamLoadScope?.cancel()
        streamLoadScope = null
        streamLoadJob = null
        sourceChipErrorDismissJob?.cancel()
    }

    /**
     * Get the resume position (in ms) for the given playback info.
     * Returns 0 if no progress is saved.
     */
    suspend fun getResumePositionMs(playbackInfo: StreamPlaybackInfo): Long {
        val contentId = playbackInfo.contentId ?: return 0L
        val progress = if (playbackInfo.season != null && playbackInfo.episode != null) {
            watchProgressRepository.getEpisodeProgress(
                contentId,
                playbackInfo.season,
                playbackInfo.episode,
                playbackInfo.profileId
            )
        } else {
            watchProgressRepository.getProgress(contentId, playbackInfo.profileId)
        }
        val wp = progress.first() ?: return 0L
        // Don't resume if completed
        if (wp.isCompleted()) return 0L
        return wp.position
    }

    /**
     * Launch external player via the centralized [ExternalPlaybackTracker].
     * Handles metadata, keep-alive service, Zidoo polling, and ActivityResult - all
     * independently of composable lifecycle.
     *
     * If "Forward subtitles to external player" is enabled, fetches subtitles in
     * preferred language before launching (with overlay feedback).
     */
    suspend fun launchExternalPlayer(
        playbackInfo: StreamPlaybackInfo,
        url: String,
        resumePositionMs: Long = 0L,
        startFromBeginning: Boolean = false,
        autoLaunch: Boolean = false,
        context: android.content.Context
    ) {
        val usenet = com.nuvio.tv.core.usenet.UsenetSidecar.isSessionUrl(url)
        val launchJob = kotlinx.coroutines.currentCoroutineContext()[Job]
        if (usenet) usenetPlayerLaunchJob = launchJob
        try {
            launchExternalPlayerPrepared(playbackInfo, url, resumePositionMs, startFromBeginning, autoLaunch, context)
        } finally {
            if (usenet && usenetPlayerLaunchJob === launchJob) usenetPlayerLaunchJob = null
            // After a successful launch handoff this is a no-op. Otherwise an
            // exception/cancellation during subtitle or resume preparation must
            // release the session that never reached a player.
            if (usenet) pendingUsenetPlayback.release(url)
        }
    }

    private suspend fun launchExternalPlayerPrepared(
        playbackInfo: StreamPlaybackInfo,
        url: String,
        resumePositionMs: Long,
        startFromBeginning: Boolean,
        autoLaunch: Boolean,
        context: android.content.Context
    ) {
        /*
         * The question is asked from the selected source before resolve; this path only launches
         * the player after that answer. Do not ask again here.
         */
        streamRepository.setLocalPluginSearchPaused(true)
        externalOverlayHideJob?.cancel()
        // Preserve the current message; blanking it made the card's Crossfade flash
        // empty before the subtitle/skip fetch set the next one.
        updateUiStateIfChanged {
            it.copy(
                showDirectAutoPlayOverlay = true,
                externalPlayerOverlayVisible = true
            )
        }

        // Persist only the stream that actually launches. A missing group clears stale reuse state.
        persistBingeGroupForPlayback(playbackInfo)

        var playUrl = url
        if (playbackInfo.isTorrent || url.startsWith("torrent:")) {
            val torrentSettingsData = torrentSettings.settings.first()
            val statsHidden = torrentSettingsData.hideTorrentStats

            updateUiStateIfChanged {
                it.copy(
                    directAutoPlayMessage = context.getString(R.string.player_torrent_starting_engine),
                    directAutoPlayProgress = null
                )
            }
            
            val fileLimit = playbackInfo.videoSize ?: Long.MAX_VALUE
            val preloadTarget = minOf(5_242_880L, fileLimit)

            val preloadCompleted = kotlinx.coroutines.CompletableDeferred<Unit>()
            val statsJob = viewModelScope.launch {
                torrentService.state.collectLatest { torrentState ->
                    when (torrentState) {
                        is TorrentState.Idle -> { /* No-op */ }
                        is TorrentState.Connecting -> {
                            updateUiStateIfChanged {
                                it.copy(
                                    directAutoPlayMessage = context.getString(R.string.player_torrent_connecting_peers),
                                    directAutoPlayProgress = null
                                )
                            }
                        }
                        is TorrentState.Streaming -> {
                            val message = if (statsHidden) {
                                null
                            } else {
                                val speed = formatSpeed(context, torrentState.downloadSpeed)
                                val peerInfo = context.getString(R.string.player_torrent_peer_info, torrentState.seeds, torrentState.peers)
                                val mbLoaded = formatMB(context, torrentState.loadedBytes)
                                context.getString(R.string.player_torrent_loading_status, mbLoaded, peerInfo, speed)
                            }

                            val progress = (torrentState.deliveredBytes.toFloat() / preloadTarget).coerceIn(0f, 1f)

                            updateUiStateIfChanged {
                                it.copy(
                                    directAutoPlayMessage = message,
                                    directAutoPlayProgress = progress
                                )
                            }

                            if (torrentState.deliveredBytes >= preloadTarget) {
                                preloadCompleted.complete(Unit)
                            }
                        }
                        is TorrentState.Error -> {
                            preloadCompleted.completeExceptionally(Exception(torrentState.message))
                        }
                    }
                }
            }

            var call: okhttp3.Call? = null
            var fetchJob: kotlinx.coroutines.Job? = null
            var keepStreamForPlayer = false
            try {
                val trackers = playbackInfo.sources
                    ?.filter { it.startsWith("tracker:") }
                    ?.map { it.removePrefix("tracker:") }
                    ?: emptyList()
                val localUrl = torrentService.startStream(
                    infoHash = playbackInfo.infoHash ?: "",
                    fileIdx = playbackInfo.fileIdx,
                    filename = playbackInfo.filename,
                    trackers = trackers
                )
                playUrl = localUrl
                isTorrentStreamStarted = true

                val client = okhttp3.OkHttpClient.Builder()
                    .dns(com.nuvio.tv.core.network.IPv4FirstDns())
                    .socketFactory(com.nuvio.tv.core.network.NoDelaySocketFactory)
                    .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
                    .build()
                val request = okhttp3.Request.Builder()
                    .url(localUrl)
                    .build()
                val activeCall = client.newCall(request)
                call = activeCall

                fetchJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        activeCall.execute().use { response ->
                            if (response.isSuccessful) {
                                val byteStream = response.body?.byteStream()
                                val buffer = ByteArray(16384)
                                while (this@launch.isActive) {
                                    val read = byteStream?.read(buffer) ?: -1
                                    if (read == -1) break
                                }
                            }
                        }
                    } catch (e: Exception) {
                        Log.d(TAG, "Preload background HTTP request cancelled or failed: ${e.message}")
                    }
                }

                val preloaded = kotlinx.coroutines.withTimeoutOrNull(60_000L) {
                    preloadCompleted.await()
                    true
                } ?: false

                if (!preloaded) {
                    throw Exception(context.getString(R.string.torrent_error_start_timeout, 60))
                }
                keepStreamForPlayer = true
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start torrent stream for external player", e)
                updateUiStateIfChanged {
                    it.copy(
                        showDirectAutoPlayOverlay = false,
                        externalPlayerOverlayVisible = false,
                        directAutoPlayMessage = null,
                        directAutoPlayProgress = null,
                        playbackErrorMessage = context.getString(
                            R.string.player_error_failed_start_torrent,
                            e.message ?: context.getString(R.string.error_unknown)
                        )
                    )
                }
                externalPlaybackTracker.releaseAutoNextOverlay(forceRelease = true)
                streamRepository.setLocalPluginSearchPaused(false)
                return
            } finally {
                call?.cancel()
                fetchJob?.cancel()
                statsJob.cancel()
                if (!keepStreamForPlayer && isTorrentStreamStarted) {
                    torrentService.stopStream()
                    isTorrentStreamStarted = false
                }
            }
        }

        externalPlayerLaunched = true
        // Block stopExternalPlayerTracking during subtitle fetch and player launch.
        // Will be set to real timestamp right before the player intent is sent.
        externalPlayerLaunchTimeMs = Long.MAX_VALUE

        val contentId = playbackInfo.contentId ?: videoId.substringBefore(":")
        val metadata = com.nuvio.tv.core.player.ExternalPlaybackMetadata(
            contentId = contentId,
            contentType = playbackInfo.contentType ?: "movie",
            contentName = playbackInfo.contentName ?: playbackInfo.title,
            poster = playbackInfo.poster,
            backdrop = playbackInfo.backdrop,
            logo = playbackInfo.logo,
            videoId = playbackInfo.videoId ?: contentId,
            season = playbackInfo.season,
            episode = playbackInfo.episode,
            episodeTitle = playbackInfo.episodeTitle,
            year = playbackInfo.year,
            profileId = playbackInfo.profileId
        )

        var launched = false
        try {
            val settings = playerSettingsDataStore.playerSettings.first()
            val subtitleInputs = if (settings.externalPlayerForwardSubtitles) {
                fetchSubtitlesForExternalPlayer(metadata, playbackInfo, settings)
            } else {
                null
            }
            if (settings.externalPlayerSendSkipSegments) {
                updateUiStateIfChanged {
                    it.copy(
                        directAutoPlayMessage = if (settings.showPlayerLoadingStatus) {
                            context.getString(R.string.external_player_loading_skip_segments)
                        } else {
                            null
                        },
                        directAutoPlayProgress = null
                    )
                }
            }

            // Set timestamp right before actual launch so the 500ms guard
            // protects against spurious ON_RESUME after the player intent is sent.
            externalPlayerLaunchTimeMs = System.currentTimeMillis()

            launched = externalPlaybackTracker.launchPlayer(
                metadata = metadata,
                url = playUrl,
                title = metadata.buildPlayerTitle(),
                headers = playbackInfo.headers,
                resumePositionMs = resumePositionMs,
                startFromBeginning = startFromBeginning,
                subtitles = subtitleInputs,
                autoLaunch = autoLaunch,
                nextEpisodeSnapshot = playbackMetaVideos?.let { videos ->
                    externalPlaybackTracker.resolveNextEpisodeSnapshot(metadata, videos)
                },
                ownsTorrentStream = isTorrentStreamStarted,
                context = context
            )
            if (launched) {
                rememberPlayedPlugin(playbackInfo.bingeGroup)
                // The external player cannot close the Usenet session; stopExternalPlayerTracking does.
                pendingUsenetPlayback.handoffExternal(playbackInfo.url)
            }
        } finally {
            if (!launched) {
                pendingUsenetPlayback.release(playbackInfo.url)
                abortExternalHandoff()
            }
        }
    }

    private fun abortExternalHandoff() {
        if (externalPlaybackTracker.isOwningTorrentStream) return
        streamRepository.setLocalPluginSearchPaused(false)
        externalPlayerLaunched = false
        externalPlayerLaunchTimeMs = 0L
        if (isTorrentStreamStarted) {
            torrentService.stopStream()
            isTorrentStreamStarted = false
        }
        updateUiStateIfChanged {
            it.copy(
                showDirectAutoPlayOverlay = false,
                externalPlayerOverlayVisible = false,
                directAutoPlayMessage = null,
                directAutoPlayProgress = null
            )
        }
    }

    /**
     * Fetch subtitles in preferred language for external player.
     * Shows "Loading subtitles..." on overlay during fetch.
     * Returns null on failure (player launches without subtitles).
     */
    private suspend fun fetchSubtitlesForExternalPlayer(
        metadata: com.nuvio.tv.core.player.ExternalPlaybackMetadata,
        playbackInfo: StreamPlaybackInfo,
        settings: PlayerSettings
    ): List<com.nuvio.tv.core.player.SubtitleInput>? {
        val preferred = settings.subtitleStyle.preferredLanguage.trim().lowercase()
        if (preferred == "none") return null

        val preferredLanguages = listOfNotNull(
            preferred,
            settings.subtitleStyle.secondaryPreferredLanguage?.trim()?.lowercase()
                ?.takeIf { it != "none" && it.isNotBlank() },
            settings.subtitleStyle.tertiaryPreferredLanguage?.trim()?.lowercase()
                ?.takeIf { it != "none" && it.isNotBlank() }
        ).distinct()

        if (preferredLanguages.isEmpty()) return null

        val showLoadingStatus = settings.showPlayerLoadingStatus
        updateUiStateIfChanged {
            it.copy(
                directAutoPlayMessage = if (showLoadingStatus) {
                    context.getString(R.string.subtitle_loading_addon)
                } else {
                    null
                }
            )
        }

        return try {
            val addonSubtitles = subtitleRepository.getSubtitles(
                type = metadata.contentType,
                id = metadata.contentId,
                videoId = metadata.videoId,
                videoHash = playbackInfo.videoHash,
                videoSize = playbackInfo.videoSize,
                filename = playbackInfo.filename,
                onProgress = { completed, total, addonName ->
                    val msg = if (completed == 0) {
                        context.getString(R.string.player_loading_subtitles_from, total)
                    } else if (addonName != null) {
                        context.getString(R.string.player_loading_subtitles_addon, addonName, completed, total)
                    } else {
                        context.getString(R.string.player_loading_subtitles_progress, completed, total)
                    }
                    if (showLoadingStatus) {
                        updateUiStateIfChanged { it.copy(directAutoPlayMessage = msg) }
                    }
                }
            )
            val allSubtitles = (
                StreamSidecarSubtitles.forUrl(playbackUrlFor(playbackInfo).orEmpty()) + addonSubtitles
            ).distinctBy { "${it.id}|${it.url}" }

            // Filter to preferred languages only
            val filtered = allSubtitles.filter { subtitle ->
                preferredLanguages.any { lang ->
                    com.nuvio.tv.ui.screens.player.PlayerSubtitleUtils.matchesLanguageCode(
                        subtitle.lang, lang
                    )
                }
            }

            if (filtered.isEmpty()) {
                Log.d(TAG, "No subtitles found for preferred languages: $preferredLanguages")
                null
            } else {
                Log.d(TAG, "Found ${filtered.size} subtitles for external player, downloading to cache...")
                val inputs = filtered.map { subtitle ->
                    com.nuvio.tv.core.player.SubtitleInput(
                        url = subtitle.url,
                        name = "${subtitle.getDisplayLanguage()} - ${subtitle.addonName}",
                        lang = subtitle.lang
                    )
                }
                // Download subtitle files to local cache and convert to content:// URIs
                subtitleFileCache.cacheSubtitles(
                    inputs,
                    episode?.let { com.nuvio.tv.core.player.SubtitleEpisode(season = season, episode = it) },
                )
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (e: Exception) {
            Log.w(TAG, "Failed to fetch subtitles for external player", e)
            null
        }
    }

    private fun buildScrobbleItem(playbackInfo: StreamPlaybackInfo): TrackingMediaReference? =
        buildScrobbleItem(
            contentId = playbackInfo.contentId,
            contentType = playbackInfo.contentType,
            videoId = playbackInfo.videoId,
            title = playbackInfo.contentName ?: playbackInfo.title,
            releaseInfo = playbackInfo.year,
            seasonNumber = playbackInfo.season,
            episodeNumber = playbackInfo.episode,
            episodeTitle = playbackInfo.episodeTitle
        )

    /**
     * Builds the tracking item from the screen's own metadata, without touching the stream loader.
     *
     * The selected source does not change the item: the player already resolved the same fields
     * from the saved state when it built its own scrobble. The question only needs that item, so it
     * must not call `getStreamForPlayback`, which cancels the current stream and badge loads.
     */
    private fun buildCurrentMediaScrobbleItem(): TrackingMediaReference? =
        buildScrobbleItem(
            contentId = contentId ?: videoId.substringBefore(":"),
            contentType = contentType,
            videoId = videoId,
            title = contentName ?: title,
            releaseInfo = year,
            seasonNumber = season,
            episodeNumber = episode,
            episodeTitle = episodeName
        )

    /**
     * The single item builder shared by the pre-play question and the player paths, so the two
     * cannot disagree about the series, episode, or external ids the grant is keyed by.
     */
    private fun buildScrobbleItem(
        contentId: String?,
        contentType: String?,
        videoId: String?,
        title: String?,
        releaseInfo: String?,
        seasonNumber: Int?,
        episodeNumber: Int?,
        episodeTitle: String?
    ): TrackingMediaReference? {
        val rawContentId = contentId ?: return null
        val reference = buildTrackingMediaReference(
            contentType = contentType ?: "movie",
            parentMetaId = rawContentId,
            videoId = videoId,
            title = title,
            releaseInfo = releaseInfo,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            episodeTitle = episodeTitle
        )
        return reference.takeIf { media ->
            media.hasResolvableIdentity &&
                (media.kind == TrackingMediaKind.MOVIE ||
                    media.kind == TrackingMediaKind.ANIME ||
                    media.episode != null)
        }
    }

}

internal fun withComputedBadges(
    groups: List<AddonStreams>,
    computed: Map<String, List<StreamBadge>>,
    keyOf: (Stream) -> String
): List<AddonStreams> {
    var changed = false
    val updated = groups.map { group ->
        var groupChanged = false
        val streams = group.streams.map { stream ->
            val badges = computed[keyOf(stream)]
            if (badges != null && badges != stream.badges) {
                groupChanged = true
                stream.copy(badges = badges)
            } else {
                stream
            }
        }
        if (groupChanged) {
            changed = true
            group.copy(streams = streams)
        } else {
            group
        }
    }
    return if (changed) updated else groups
}

private fun Stream.badgeMergeKey(): String {
    serverTarget?.let { target -> return "$addonName|${target.key()}" }
    infoHash?.lowercase()?.let { hash -> return "$addonName|$hash:${fileIdx ?: ""}" }
    // Use the playable URL as primary key - but for streams without a playable URL
    // (e.g. statistic/informational entries that only have externalUrl), fall back
    // to name+title+description to avoid all such streams collapsing to one key.
    val playableUrl = url ?: clientResolve?.let { resolve ->
        resolve.stream?.raw?.filename ?: resolve.infoHash
    }
    if (playableUrl != null) {
        val nameSuffix = name?.takeIf { it.isNotBlank() }?.let { "|$it" } ?: ""
        return "$addonName|$playableUrl$nameSuffix"
    }
    return "$addonName|${name}:${title}:${description?.hashCode() ?: 0}"
}

data class StreamPlaybackInfo(
    val url: String?,
    val title: String,
    val streamName: String,
    val year: String?,
    val isExternal: Boolean,
    val isTorrent: Boolean,
    val infoHash: String?,
    val ytId: String?,
    val headers: Map<String, String>?,
    // Watch progress metadata
    val contentId: String?,
    val contentType: String?,
    val contentName: String?,
    val poster: String?,
    val backdrop: String?,
    val logo: String?,
    val videoId: String?,
    val season: Int?,
    val episode: Int?,
    val episodeTitle: String?,
    val bingeGroup: String?,
    val profileId: Int,
    val filename: String? = null,
    val videoHash: String? = null,
    val videoSize: Long? = null,
    val runtimeMinutes: Int? = null,
    val addonName: String? = null,
    val addonLogo: String? = null,
    val streamDescription: String? = null,
    val fileIdx: Int? = null,
    val sources: List<String>? = null,
    val contentLanguage: String? = null,
    // Time to first frame: SystemClock.elapsedRealtime() at the press that started this
    // launch (title press for auto-select, stream selection for manual).
    val launchStartedAtMs: Long? = null,
    val audioDelayMs: Int? = null,
    val audioDelayLanguage: String? = null,
    /** ClearKey DRM pairs: only the internal player can be handed them. */
    val clearKeys: String? = null,
    val isServerStream: Boolean = false,
    /** The link was taken from the reuse-last-link cache, not picked fresh from add-ons. */
    val fromLinkCache: Boolean = false,
    val streamType: String? = null
) {
    /** A media server link or ClearKey keys cannot be handed to an external player. */
    val forcesInternalPlayer: Boolean get() = isServerStream || clearKeys != null
}

private fun playbackUrlFor(playbackInfo: StreamPlaybackInfo): String? =
    playbackInfo.url?.takeIf { it.isNotBlank() }
        ?: if (playbackInfo.isTorrent) playbackInfo.infoHash?.let { "torrent://$it" } else null

private fun Stream.isReadyForDebridPreparation(): Boolean =
    getStreamUrl() == null &&
        (isDirectDebrid() || (needsLocalDebridResolve() && debridCacheStatus?.state == StreamDebridCacheState.CACHED))

private fun formatSpeed(context: android.content.Context, bytesPerSec: Long): String {
    return when {
        bytesPerSec >= 1_048_576 -> context.getString(R.string.unit_speed_mb_s, String.format("%.1f", bytesPerSec / 1_048_576.0))
        bytesPerSec >= 1_024 -> context.getString(R.string.unit_speed_kb_s, String.format("%.0f", bytesPerSec / 1_024.0))
        else -> context.getString(R.string.unit_speed_b_s, bytesPerSec)
    }
}

private fun formatMB(context: android.content.Context, bytes: Long): String =
    context.getString(R.string.unit_size_mb, String.format("%.1f", bytes / 1_048_576.0))

/** Whether a source in the priority order has answered, read from what the search still waits for. */
internal fun answeredBy(key: com.nuvio.tv.core.streamrules.SourceKey, allButPlugins: Boolean, searching: Set<String>?, usenetOwed: Boolean = false): Boolean = when {
    key.kind == com.nuvio.tv.core.streamrules.SourceKind.USENET && usenetOwed -> false
    else -> answeredWithoutUsenetDebt(key, allButPlugins, searching)
}

private fun answeredWithoutUsenetDebt(key: com.nuvio.tv.core.streamrules.SourceKey, allButPlugins: Boolean, searching: Set<String>?): Boolean = when (key.kind) {
    com.nuvio.tv.core.streamrules.SourceKind.PLUGIN -> false
    com.nuvio.tv.core.streamrules.SourceKind.ADDON, com.nuvio.tv.core.streamrules.SourceKind.USENET ->
        allButPlugins || (searching != null && key.id !in searching)
    else -> allButPlugins
}
