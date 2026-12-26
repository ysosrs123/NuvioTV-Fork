package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.core.stream.withFileSizeVisibility
import com.nuvio.tv.core.stream.withProgress
import com.nuvio.tv.core.stream.withSourceLineVisibility
import kotlinx.coroutines.flow.stateIn
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.health.AddonHealthStore
import com.nuvio.tv.core.health.HealthOutcome
import com.nuvio.tv.core.player.StreamAutoPlayPolicy
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.poster.withCustomPosterUrls
import com.nuvio.tv.core.streamrules.TitleKind
import com.nuvio.tv.core.tmdb.TmdbEnrichment
import com.nuvio.tv.core.tmdb.TmdbMetadataService
import com.nuvio.tv.data.repository.MetaCaller
import kotlinx.coroutines.async
import com.nuvio.tv.data.repository.hasNumberedEpisodes
import com.nuvio.tv.data.repository.withEpisodesFrom
import com.nuvio.tv.data.repository.TITLE_PAGE_META_CALLER
import kotlinx.coroutines.flow.flowOn
import com.nuvio.tv.core.tmdb.TmdbMovieCollection
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.MDBListSettingsDataStore
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.local.TraktAuthDataStore
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.repository.AddonEpisodeAirDate
import com.nuvio.tv.data.repository.rankedEntries
import com.nuvio.tv.data.repository.ImdbEpisodeRatingsRepository
import com.nuvio.tv.data.trailer.TrailerPlaybackFailures
import com.nuvio.tv.data.trailer.YouTubeUnplayableReason
import com.nuvio.tv.data.trailer.lookupOwnTrailers
import com.nuvio.tv.data.trailer.retryTrailerPreviewAfterFailure
import com.nuvio.tv.data.trailer.trailerPreviewYtIds
import com.nuvio.tv.data.repository.MDBListRepository
import com.nuvio.tv.data.repository.TraktCommentsService
import com.nuvio.tv.data.repository.TraktRelatedService
import com.nuvio.tv.data.repository.parseContentIds
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.LibraryEntryInput
import com.nuvio.tv.domain.model.LibrarySourceMode
import com.nuvio.tv.domain.model.ListMembershipChanges
import com.nuvio.tv.core.tracking.TrackingMembershipApplyResult
import com.nuvio.tv.core.tracking.TrackingProviderId
import com.nuvio.tv.domain.model.libraryToggleMessage
import com.nuvio.tv.core.tracking.TrackingHistoryItem
import com.nuvio.tv.core.tracking.TrackingMembershipRemovalConfirmation
import com.nuvio.tv.core.tracking.TrackingRefreshIntent
import com.nuvio.tv.core.tracking.buildTrackingMediaReference
import com.nuvio.tv.data.simkl.rewatchedCatalogueEpisodesOf
import com.nuvio.tv.data.simkl.simklHistoryRewatchWasRecorded
import com.nuvio.tv.core.tracking.changedTrackingMembership
import com.nuvio.tv.core.tracking.mergeTrackingMembershipWithTabs
import com.nuvio.tv.core.tracking.toggleTrackingMembershipSelection
import com.nuvio.tv.core.tracking.TrackingProgressRefreshCoordinator
import com.nuvio.tv.domain.model.MDBListRatings
import com.nuvio.tv.domain.model.MDBListSettings
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.MetaTrailer
import com.nuvio.tv.domain.model.NextToWatch
import com.nuvio.tv.domain.model.resolveContentLanguage
import com.nuvio.tv.domain.model.TmdbSettings
import com.nuvio.tv.domain.model.TraktCommentReview
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.enabledAddons
import com.nuvio.tv.domain.model.isSeriesLikeType
import com.nuvio.tv.domain.model.isSeriesWithWatchableEpisodes
import com.nuvio.tv.domain.model.isWatchedAsOneItem
import com.nuvio.tv.domain.repository.LibraryRepository
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.domain.repository.WatchProgressRepository
import com.nuvio.tv.data.local.WatchedItemsPreferences
import com.nuvio.tv.data.local.TrailerSettingsDataStore
import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.ui.components.posteroptions.TitleAlias
import com.nuvio.tv.ui.components.posteroptions.isInLibraryOrAlias
import com.nuvio.tv.ui.components.posteroptions.toggleDefaultMerging
import com.nuvio.tv.data.mediaserver.withoutUnmarked
import com.nuvio.tv.data.trailer.TrailerService
import com.nuvio.tv.core.util.withAppLocale
import com.nuvio.tv.core.util.isUnreleased
import com.nuvio.tv.core.util.selectEpisodeReleaseValue
import com.nuvio.tv.domain.model.isFlaggedUnavailable
import java.time.LocalDate
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.nuvio.tv.R
import com.nuvio.tv.core.build.AppFeaturePolicy
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

private const val TAG = "MetaDetailsViewModel"
private const val STREAM_PREFETCH_DEBOUNCE_MS = 300L

// Episode focus moves on every D-pad press while scrolling a season,
// which is far faster than opening a details page, so this is deliberately
// longer than STREAM_PREFETCH_DEBOUNCE_MS. collectLatest cancels a pending
// delay when focus moves again, so scrolling past an episode starts no work
// at all and only a deliberate pause triggers a scrape. 2x the hero debounce.
private const val EPISODE_FOCUS_PREFETCH_DEBOUNCE_MS = 600L

private const val SERVER_STATES_TIMEOUT_MS = 3_000L
private const val ADDON_RETRY_WINDOW_MS = 60_000L
internal const val HERO_TEXT_WAIT_MS = 300L

/**
 * Whether pressing Back on the full-screen trailer should hand playback back to the
 * detail page as a background trailer instead of stopping it.
 */
/** Only a trailer the viewer opened with the Trailer button holds the dim off; previews leave it to the dimmer. */
internal fun trailerHoldsDimOff(isTrailerPlaying: Boolean, showTrailerControls: Boolean): Boolean =
    isTrailerPlaying && showTrailerControls

internal fun shouldContinueTrailerInBackgroundOnBack(
    isTrailerPlaying: Boolean,
    autoplayEnabled: Boolean,
    playInBackground: Boolean
): Boolean = isTrailerPlaying && autoplayEnabled && playInBackground

internal enum class SeasonSelectionMode {
    FOLLOW_PROGRESS,
    MANUAL,
    ENTRY_EPISODE;

    fun afterEpisodeWatchedChange(): SeasonSelectionMode =
        if (this == ENTRY_EPISODE) FOLLOW_PROGRESS else this
}

@HiltViewModel
class MetaDetailsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val metaRepository: MetaRepository,
    // Used only to pre-scrape the play target while this page is open.
    private val streamRepository: com.nuvio.tv.domain.repository.StreamRepository,
    private val tmdbSettingsDataStore: TmdbSettingsDataStore,
    private val tmdbService: TmdbService,
    private val tmdbMetadataService: TmdbMetadataService,
    private val imdbEpisodeRatingsRepository: ImdbEpisodeRatingsRepository,
    private val mdbListRepository: MDBListRepository,
    private val mdbListSettingsDataStore: MDBListSettingsDataStore,
    private val libraryRepository: LibraryRepository,
    private val watchProgressRepository: WatchProgressRepository,
    private val watchedItemsPreferences: WatchedItemsPreferences,
    private val trailerService: TrailerService,
    private val trailerSettingsDataStore: TrailerSettingsDataStore,
    private val trailerPlayerPool: com.nuvio.tv.core.player.TrailerPlayerPool,
    private val traktAuthDataStore: TraktAuthDataStore,
    private val traktCommentsService: TraktCommentsService,
    private val traktRelatedService: TraktRelatedService,
    private val traktSettingsDataStore: TraktSettingsDataStore,
    private val simklRelatedService: com.nuvio.tv.data.simkl.SimklRelatedService,
    private val weTrakrRelatedService: com.nuvio.tv.data.wetrakr.WeTrakrRelatedService,
    private val simklAuthRepository: com.nuvio.tv.data.simkl.SimklAuthRepository,
    private val layoutPreferenceDataStore: LayoutPreferenceDataStore,
    private val episodeShuffleStore: com.nuvio.tv.data.local.EpisodeShuffleStore,
    private val episodeShuffle: com.nuvio.tv.domain.model.EpisodeShuffle,
    private val playerSettingsDataStore: PlayerSettingsDataStore,
    private val parentalGuideRepository: com.nuvio.tv.data.repository.ParentalGuideRepository,
    private val watchedSeriesStateHolder: com.nuvio.tv.data.local.WatchedSeriesStateHolder,
    val posterOptions: com.nuvio.tv.ui.components.posteroptions.PosterOptionsController,
    private val simklSyncRepository: com.nuvio.tv.data.simkl.SimklSyncRepository,
    private val simklTrackingHistoryWriter: com.nuvio.tv.data.simkl.SimklTrackingHistoryWriter,
    private val prefetchSelectionSupplier: com.nuvio.tv.core.stream.PrefetchSelectionSupplier,
    savedStateHandle: SavedStateHandle,
    private val healthStore: AddonHealthStore,
    private val trackingProgressRefreshCoordinator: TrackingProgressRefreshCoordinator,
    // Scopes the watched-episodes refresh to the active profile.
    private val profileManager: com.nuvio.tv.core.profile.ProfileManager,
    private val streamBadgeSettingsDataStore: com.nuvio.tv.data.local.StreamBadgeSettingsDataStore,
    private val serverEpisodeStates: com.nuvio.tv.data.mediaserver.ServerEpisodeStates,
    private val addonRepository: com.nuvio.tv.domain.repository.AddonRepository,
    private val calendarComingUp: com.nuvio.tv.ui.screens.home.CalendarComingUpSource,
    private val screensaverController: com.nuvio.tv.core.player.ScreensaverController,
    private val localizedTitleLookup: com.nuvio.tv.core.tmdb.LocalizedTitleLookup
) : ViewModel() {
    private val traceSetup = com.nuvio.tv.core.performance.DetailEntryTrace.mark("viewmodel_setup")
    private val itemId: String = savedStateHandle["itemId"] ?: ""
    /** The id the page was opened with; a poster menu may have saved the title under it. */
    val navigationItemId: String get() = itemId
    private val isServerItem = ServerItemRef.isServerId(itemId)
    private val itemType: String = savedStateHandle["itemType"] ?: ""
    private val preferredAddonBaseUrl: String? = savedStateHandle.get<String>("addonBaseUrl")
        ?.takeUnless { it.startsWith(com.nuvio.tv.core.catalog.BuiltInCatalogs.BASE_PREFIX) }

    private val _uiState = MutableStateFlow(MetaDetailsUiState())
    private val shuffleVisit = System.nanoTime()
    val uiState: StateFlow<MetaDetailsUiState> = combine(
        _uiState, episodeShuffleStore.profiles, watchProgressRepository.continueWatching
    ) { state, profile, progress ->
        applyDetailShuffle(state, profile, progress, episodeShuffle, shuffleVisit, localizedContext)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, MetaDetailsUiState())

    // The details page resolves its play target (NextToWatch -> the
    // "Next S1 E2" / "Resume ..." button) well before the press, but the addon
    // scrape cannot start until StreamScreenViewModel exists, which is after it.
    // That scrape takes about 2-3 s on every play, so kick it off here instead.
    //
    // Debounced so an accidental open that is immediately backed out of does not
    // scrape. Every millisecond of debounce is a millisecond of head start given
    // up, so it is deliberately short. StreamPrefetchCache keeps at most one
    // prefetch in flight and drops the result if nothing consumes it.
    private data class StreamPrefetchTarget(
        val type: String,
        val videoId: String,
        val season: Int?,
        val episode: Int?,
        /** The meta id, for the binge-group cache the stream screen reads. */
        val contentId: String?,
        val runtimeMs: Long? = null
    ) {
        fun withLength(meta: Meta?) = copy(runtimeMs = TitleKind.lengthMs(TitleKind.lengthMinutes(meta, season, episode)))
    }

    private var metaLoadJob: Job? = null
    private var addonRetryJob: Job? = null
    private var addonUrlsAtLoad: List<String>? = null
    private val presentationGate = DetailPresentationGate()
    private val secondaryContentReady = MutableStateFlow(false)
    val secondaryReady = secondaryContentReady.asStateFlow()
    private val detailsResumed = MutableStateFlow(true)
    /** A show's page made from TMDB is up before its episodes are; until then there is nothing to search sources for. */
    @Volatile
    private var tmdbEpisodesLoading = false
    private var playbackStopsWhenLeft: Int? = null
    private var lastStreamPrefetchKey: String? = null
    private var lastStreamPrefetchLength: Long? = null
    private var streamPrefetchJob: Job? = null

    /** Fork: details-page source line. Key of the hero-target prefetch; SEARCHING until the supplier signals. */
    private val heroSourceKey = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val heroSourceSignal: kotlinx.coroutines.flow.StateFlow<com.nuvio.tv.core.stream.SourcePrefetchSignal?> =
        kotlinx.coroutines.flow.combine(
            heroSourceKey,
            prefetchSelectionSupplier.uiSignals,
            playerSettingsDataStore.playerSettings,
            streamBadgeSettingsDataStore.settings,
            streamRepository.searchProgress
        ) { key, sig, settings, badgeSettings, progress ->
            when {
                key == null || !heroSourceLineOn(settings.speculativeStreamSearchEnabled, settings.streamAutoPlayMode) -> null
                sig?.uiKey != key -> com.nuvio.tv.core.stream.SourcePrefetchSignal(
                    key, com.nuvio.tv.core.stream.SourcePrefetchPhase.SEARCHING, null
                )
                else -> sig.withFileSizeVisibility(badgeSettings.showFileSizeBadges)
            }?.withProgress(progress?.takeIf {
                com.nuvio.tv.core.stream.StreamPrefetchCache.keyOf(it.type, it.videoId, it.season, it.episode) == key
            }).withSourceLineVisibility(settings.showSourceLineBadges, settings.showSourceLineReleaseGroup)
        }.stateIn(
            viewModelScope,
            kotlinx.coroutines.flow.SharingStarted.Eagerly,
            null
        )

    private val heroSourceRowObserver: Job = viewModelScope.launch {
        playerSettingsDataStore.playerSettings
            .map { heroSourceRowFor(it.speculativeStreamSearchEnabled, it.streamAutoPlayMode, it.showSourceLineBadges) }
            .distinctUntilChanged()
            .collect { row -> _uiState.update { it.copy(heroSourceRow = row) } }
    }

    /** What Home showed for this title, so the page opens with the same words. */
    internal val homeDescription: String? =
        com.nuvio.tv.ui.screens.home.HeroBackdropState.takeOpeningText(itemId, itemType)

    /** What a list showed for this title, to give the placeholder the page's height. Not a text to show. */
    internal val heightDescription: String? =
        com.nuvio.tv.ui.screens.home.HeroBackdropState.takeHeightText(itemId, itemType)

    /**
     * Kick the stream prefetch as early as the play target is knowable -
     * at raw-meta time, before enrichment - so the prewarm has the maximum head
     * start to finish before the user presses. Mirrors the post-applyMeta
     * observer's target selection exactly (movie -> the meta id; series -> the
     * nextToWatch episode, or nothing when there is no next), so the key matches
     * and the observer's later fire is a dedup no-op rather than a re-scrape.
     */
    private fun launchEarlyStreamPrefetch(rawMeta: Meta) {
        viewModelScope.launch {
            val isSeries = rawMeta.videos.any { it.season != null }
            val target: StreamPrefetchTarget? = if (isSeries) {
                val (progressMap, watchedEpisodes) = nextToWatchSnapshotInputs()
                val current = _uiState.value.nextToWatch
                val ntw = if (
                    current != null && nextToWatchFromData &&
                    !hasNextToWatchData(progressMap, watchedEpisodes, serverStates.size)
                ) {
                    current
                } else {
                    computeNextToWatch(rawMeta, progressMap, watchedEpisodes)
                }
                // Fork: caught-up suppresses the hero
                // source line entirely - no early scrape, no hero key. The
                // Play button still targets the last episode; a press pays a
                // normal scrape under the user's auto/manual selection mode.
                // Without this gate the early path fires for the (non-null)
                // replay target and the line flashes before the observer
                // hides it.
                if (ntw.isCaughtUp) {
                    null
                } else ntw.nextVideoId?.let {
                    StreamPrefetchTarget(rawMeta.apiType, it, ntw.nextSeason, ntw.nextEpisode, rawMeta.id).withLength(rawMeta)
                }
            } else {
                StreamPrefetchTarget(rawMeta.apiType, rawMeta.id, null, null, rawMeta.id).withLength(rawMeta)
            }
            target?.let {
                onStreamPrefetchTarget(it.type, it.videoId, it.season, it.episode, it.contentId, "details_hero_early", it.runtimeMs)
            }
        }
    }

    private fun onStreamPrefetchTarget(
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
        contentId: String?,
        source: String,
        runtimeMs: Long?
    ) {
        if (!detailsResumed.value || !com.nuvio.tv.core.stream.StreamPrefetchCache.speculationAllowed.value || type.isBlank() || videoId.isBlank()) return
        val key = com.nuvio.tv.core.stream.StreamPrefetchCache.keyOf(type, videoId, season, episode)
        // The length can arrive after the first ranking: rank again, from the same list, and keep the line up meanwhile.
        val lengthArrived = key == lastStreamPrefetchKey
        if (lengthArrived && runtimeMs == lastStreamPrefetchLength) return
        lastStreamPrefetchKey = key
        lastStreamPrefetchLength = runtimeMs
        val focused = source == "episode_focus"
        val forHero = answersHeroLine(focused, key, heroSourceKey.value)
        // The focused episode can be the one the line is about: a pick it already shows stays up.
        val keepLine = lengthArrived || focused
        if (forHero) {
            if (!lengthArrived) prefetchSelectionSupplier.searchStarting(key)
            heroSourceKey.value = key
        }
        streamPrefetchJob?.cancel()
        streamPrefetchJob = viewModelScope.launch {
            presentationGate.awaitPresentation()
            delay(STREAM_PREFETCH_DEBOUNCE_MS)
            if (!detailsResumed.value) return@launch
            // Cap the prefetch's wait at the auto-play timeout when eager
            // ready is on, so a slow source (a bridge can take 6-9 s for 2-3
            // streams) does not hold up ranking and the hero
            // source line. Null = wait for full completion,
            // used when the toggle is off or the timeout is instant/unlimited.
            val capMs = playerSettingsDataStore.playerSettings.first().eagerReadyCapMs()
            prefetchSelectionSupplier.prepareFor(
                com.nuvio.tv.core.streamrules.TitleRef.of(type, contentId, videoId, season, episode,
                    _uiState.value.meta?.genres, _uiState.value.meta?.resolveContentLanguage())
            )
            val rankHero: suspend (List<com.nuvio.tv.domain.model.AddonStreams>, Boolean) -> com.nuvio.tv.core.player.PrefetchedSelection? =
                { groups, keep ->
                    prefetchSelectionSupplier.rankForPrefetch(
                        groups = groups,
                        contentId = contentId,
                        season = season,
                        episode = episode,
                        runtimeMs = TitleKind.lengthMs(TitleKind.lengthMinutes(_uiState.value.meta, season, episode)) ?: runtimeMs,
                        uiKey = if (forHero) key else null,
                        type = type,
                        videoId = videoId,
                        originalLanguage = _uiState.value.meta?.resolveContentLanguage(),
                        genres = _uiState.value.meta?.genres,
                        episodes = _uiState.value.meta?.videos,
                        keepLine = keep
                    )
                }
            var rankedWithoutPlugins = keepLine
            // Covers BOTH shapes: a movie's own id, and a series' hero
            // target (resume/next episode). Both rank locally
            // through the same supplier the Continue Watching path uses.
            com.nuvio.tv.core.stream.StreamPrefetchCache.prefetch(
                repository = streamRepository,
                type = type,
                videoId = videoId,
                season = season,
                episode = episode,
                source = source,
                capMs = capMs,
                republishOnDedup = forHero,
                onAddonsAnswered = if (forHero && prefetchSelectionSupplier.leavesPluginsOut()) {
                    { groups ->
                        rankHero(groups, keepLine)
                        // Only once it is through: cut off by the time limit, the last ranking starts on searching again.
                        rankedWithoutPlugins = true
                    }
                } else null,
                rank = { groups -> rankHero(groups, rankedWithoutPlugins) }
            )
            if (!forHero) heroSourceKey.value
                ?.takeIf { !com.nuvio.tv.core.stream.StreamPrefetchCache.isRunning(it) }
                ?.let(prefetchSelectionSupplier::searchDropped)
        }
    }


    /**
     * Prefetch for an episode picked from the list. The hero button's target
     * and the top Continue Watching entry are prefetched elsewhere; without this
     * any OTHER episode starts from cold: full scrape, full rank, full debrid
     * resolve, all after the press.
     *
     * MetaDetailsContent does not receive the ViewModel, but the episode focus
     * callback already writes lastFocusedEpisodeIdBySeason here, so this hooks
     * into that callback rather than adding a MetaDetailsEvent.
     *
     * Focus is not intent, so this is debounced harder than the hero path. The
     * cost of over-firing is bounded by StreamPrefetchCache being single-flight
     * -- a new target cancels the previous scrape. Resolution/media access is
     * never performed by focus, regardless of the optional search setting.
     */
    fun onEpisodeFocusedForPrefetch(episode: Video) {
        val meta = _uiState.value.meta ?: return
        if (episode.id.isBlank()) return
        episodeFocusPrefetchRequests.tryEmit(
            StreamPrefetchTarget(
                type = meta.apiType,
                videoId = episode.id,
                season = episode.season,
                episode = episode.episode,
                contentId = meta.id,
                runtimeMs = TitleKind.lengthMs(episode.runtime)
            )
        )
    }

    private val episodeFocusPrefetchRequests =
        MutableSharedFlow<StreamPrefetchTarget>(extraBufferCapacity = 16)

    private val episodeFocusPrefetchObserver: Job = viewModelScope.launch {
        episodeFocusPrefetchRequests
            .distinctUntilChanged()
            .collectLatest { target ->
                delay(EPISODE_FOCUS_PREFETCH_DEBOUNCE_MS)
                onStreamPrefetchTarget(
                    target.type,
                    target.videoId,
                    target.season,
                    target.episode,
                    target.contentId,
                    "episode_focus",
                    target.runtimeMs
                )
            }
    }

    private val streamPrefetchObserver: Job = viewModelScope.launch {
        _uiState
            .map { state ->
                val meta = state.meta
                val ntw = state.nextToWatch
                val nextId = ntw?.nextVideoId
                val target = when {
                    meta == null -> null
                    // Fork: caught-up is checked BEFORE nextId - the
                    // caught-up target is the non-null LAST episode, which
                    // would otherwise match the branch below and key the hero
                    // line to a replay the user did not ask to preview.
                    ntw?.isCaughtUp == true -> null
                    // Series: the hero button plays this exact video id.
                    nextId != null -> StreamPrefetchTarget(meta.apiType, nextId, ntw?.nextSeason, ntw?.nextEpisode, meta.id)
                    // Movie: the hero button plays the meta id itself.
                    state.seasons.isEmpty() && !tmdbEpisodesLoading -> StreamPrefetchTarget(meta.apiType, meta.id, null, null, meta.id)
                    else -> null
                }
                target to meta
            }
            .distinctUntilChanged { old, new -> old.first == new.first && old.second === new.second }
            .map { (target, meta) -> target?.withLength(meta) }
            .distinctUntilChanged()
            .combine(com.nuvio.tv.core.stream.StreamPrefetchCache.speculationAllowed) { target, enabled ->
                target.takeIf { enabled }
            }
            .combine(detailsResumed) { target, resumed -> target.takeIf { resumed } }
            .collectLatest { target ->
                if (target != null) {
                    onStreamPrefetchTarget(
                        target.type,
                        target.videoId,
                        target.season,
                        target.episode,
                        target.contentId,
                        "details_hero",
                        target.runtimeMs
                    )
                } else {
                    // Fork: a null target must CLEAR the hero-key state.
                    // Otherwise the source line stays keyed to the previous
                    // target with no prefetch behind it and the combine
                    // synthesises SEARCHING forever (for example once a series
                    // is caught up). lastStreamPrefetchKey
                    // is cleared with it so a later return to the SAME target
                    // re-enters onStreamPrefetchTarget - re-keying the line via
                    // a cheap cache-dedup republish - instead of dedup-skipping
                    // with the line still hidden.
                    heroSourceKey.value = null
                    lastStreamPrefetchKey = null
                }
            }
    }
    private val _posterCardCornerRadiusDp = MutableStateFlow(12)
    val posterCardCornerRadiusDp: StateFlow<Int> = _posterCardCornerRadiusDp.asStateFlow()

    private val localizedContext: Context
        get() = context.withAppLocale()
    val effectiveAutoplayEnabled = playerSettingsDataStore.playerSettings
        .map(StreamAutoPlayPolicy::isEffectivelyEnabled)
        .distinctUntilChanged()

    private var idleTimerJob: Job? = null
    private var listPickerLoadJob: Job? = null
    private var loadedPickerMembership: Map<String, Boolean> = emptyMap()
    private var trailerFetchJob: Job? = null
    private var moreLikeThisJob: Job? = null
    private var collectionJob: Job? = null

    val lastFocusedEpisodeIdBySeason = mutableMapOf<Int, String>()
    private var episodeRatingsJob: Job? = null
    private var parentalGuideJob: Job? = null
    private var trailerLookupKey: Triple<String, String?, List<String>>? = null
    private var parentalGuideImdbId: String? = null
    private var nextToWatchJob: Job? = null
    private var watchedBadgeJob: Job? = null
    private val watchableEpisodesLookup = WatchableEpisodesLookup()
    @Volatile
    private var nextToWatchFromData = false

    @Volatile
    private var serverStates: List<com.nuvio.tv.data.mediaserver.ServerUserState> = emptyList()
    private var serverStatesJob: Job? = null
    private val serverUnmarks = java.util.concurrent.ConcurrentHashMap<Pair<Int, Int>, Long>()
    private var commentsJob: Job? = null
    private var commentsLoadMoreJob: Job? = null
    private var pendingDefaultLibraryToggle: LibraryEntryInput? = null
    private var mdbListSettingsAtLoad: MDBListSettings? = null

    private var trailerDelayMs = 7000L
    private var trailerAutoplayEnabled = false
    private var trailerPlayInBackground = false
    private var trailerHasPlayed = false
    private var trailerCarriedFromHome = false
    private val trailerPlaybackRetriedAt = mutableMapOf<String, Long>()
    private var sharedTrailerRetriedYtId: String? = null
    private var trailerUrlIsExternal = false
    private var seasonSelectionMode = SeasonSelectionMode.FOLLOW_PROGRESS

    private var isPlayButtonFocused = false
    private var hideUnreleasedContent = false
    private var traktCommentsEnabled = false
    private var traktAuthenticated = false
    private var moreLikeThisSourcePreference = com.nuvio.tv.data.local.MoreLikeThisSourcePreference.TRAKT

    /** Content ID used for watch-progress and watched-items lookups.
     *  Starts as the navigation [itemId] (which may be "tmdb:123") and is
     *  updated to [Meta.id] once meta loads (typically an IMDB ID like "tt0396375").
     *  This ensures progress is read from the same key it was written under. */
    private val _effectiveContentId = MutableStateFlow(itemId)
    private val seriesBadgeSync =
        SeriesWatchedBadgeSync(viewModelScope, profileManager, watchedSeriesStateHolder, watchProgressRepository)
    private val episodeSources = DetailEpisodeSources(profileManager, watchedItemsPreferences, watchProgressRepository)
    /** The profiles the state's watched episodes and episode progress were read from; null until first read. */
    private var watchedEpisodesProfileId: Int? = null
    private var episodeProgressProfileId: Int? = null
    private val _optimisticMarks = mutableSetOf<Pair<Int, Int>>()
    private val _optimisticUnmarks = mutableSetOf<Pair<Int, Int>>()

    init {
        // A trailer opened with the Trailer button is watched like a film while this page is shown.
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(
                _uiState.map { trailerHoldsDimOff(it.isTrailerPlaying, it.showTrailerControls) },
                detailsResumed
            ) { watched, resumed -> watched && resumed }
                .distinctUntilChanged()
                .collect(screensaverController::setTrailerWatched)
        }
        if (com.nuvio.tv.domain.model.ScoutFeature.available) com.nuvio.tv.core.scout.ScoutOpenedLog.mark(context, itemId, itemType)
        takeCarriedTrailer()
        posterOptions.bind(viewModelScope)
        observeMetaViewSettings()
        observeTrailerAutoplaySettings()
        observeTrailerPlaybackFailures()
        observeTraktCommentsAvailability()
        observeLibraryState()
        observeWatchProgress()
        observeMovieResumeProgress()
        observeWatchedEpisodes()
        observeMovieWatched()
        observeRelatedWatchedStatus()
        observeBlurUnwatchedEpisodes()
        observeSeasonPostersEnabled()
        observeEpisodeOptionsOverlayStyle()
        observeEpisodeSynopsisUnderRow()
        observeDetailButtonLabels()
        observeOverallRatingsVisibility()
        observeDetailImdbRatingsVisibility()
        viewModelScope.launch {
            layoutPreferenceDataStore.posterCardCornerRadiusDp
                .collect { _posterCardCornerRadiusDp.value = it }
        }
        observeShowFullReleaseDate()
        observeHideUnreleasedContent()
        observeRewatchRuns()
        loadMeta()
    }

    /**
     * Re-derives the play action when the account's rewatch runs change.
     *
     * A run is read from the account and can arrive after the screen has already computed the
     * button, so without this the button would keep offering the old watch position until something
     * else moved.
     */
    private fun observeRewatchRuns() {
        viewModelScope.launch {
            simklSyncRepository.state
                .map { state -> state.snapshot.rewatchRuns }
                .distinctUntilChanged()
                .collectLatest { calculateNextToWatch() }
        }
    }

    /**
     * The episodes the running rewatch of the item has covered, for the marker the episode list draws.
     *
     * Only a run's own episodes are collected; without a run the set is empty and the list draws its
     * marker exactly as it did before rewatches existed.
     */
    private fun refreshRewatchEpisodes() {
        val snapshot = simklSyncRepository.state.value.snapshot
        val run = rewatchRunFor(_uiState.value.meta?.id) ?: rewatchRunFor(_effectiveContentId.value)
        val episodes = run
            ?.let { active -> snapshot.rewatchSessions.rewatchedCatalogueEpisodesOf(active.contentId) }
            .orEmpty()
        _uiState.update { state ->
            if (state.rewatchEpisodes == episodes) state else state.copy(rewatchEpisodes = episodes)
        }
    }

    /** The rewatch run that matches a content id, if the account is in the middle of one. */
    private fun rewatchRunFor(contentId: String?): com.nuvio.tv.core.tracking.RewatchRunPosition? =
        simklSyncRepository.state.value.snapshot.rewatchRuns
            .firstOrNull { run -> run.matches(contentId) }

    private fun observeHideUnreleasedContent() {
        viewModelScope.launch {
            layoutPreferenceDataStore.hideUnreleasedContent
                .distinctUntilChanged()
                .collectLatest { enabled ->
                    hideUnreleasedContent = enabled
                }
        }
    }

    private fun observeMetaViewSettings() {
        viewModelScope.launch {
            layoutPreferenceDataStore.detailPageTrailerButtonEnabled
                .distinctUntilChanged()
                .collectLatest { enabled ->
                    _uiState.update { state ->
                        if (state.trailerButtonEnabled == enabled) {
                            state
                        } else {
                            state.copy(trailerButtonEnabled = enabled)
                        }
                    }
                }
        }
    }

    private fun observeTraktCommentsAvailability() {
        viewModelScope.launch {
            traktSettingsDataStore.moreLikeThisSource.collectLatest { source ->
                moreLikeThisSourcePreference = source
            }
        }
        viewModelScope.launch {
            combine(
                traktSettingsDataStore.showMetaComments,
                traktAuthDataStore.isAuthenticated
            ) { enabled, authenticated ->
                enabled to authenticated
            }
                .distinctUntilChanged()
                .collectLatest { (enabled, authenticated) ->
                    traktCommentsEnabled = enabled
                    traktAuthenticated = authenticated

                    val meta = _uiState.value.meta
                    val shouldShow = enabled && authenticated && supportsComments(meta)
                    if (!shouldShow) {
                        cancelCommentsRequests()
                    }

                    _uiState.update { state ->
                        if (shouldShow) {
                            if (state.shouldShowCommentsSection) state else state.copy(
                                shouldShowCommentsSection = true
                            )
                        } else {
                            state.copy(
                                comments = emptyList(),
                                commentsCurrentPage = 0,
                                commentsPageCount = 0,
                                isCommentsLoading = false,
                                isCommentsLoadingMore = false,
                                commentsError = null,
                                shouldShowCommentsSection = false,
                                commentsMode = CommentsMode.TITLE,
                                commentsEpisodeTarget = null,
                                selectedComment = null
                            )
                        }
                    }

                    if (meta != null) {
                        loadMoreLikeThisAsync(meta)
                    }

                    if (shouldShow && meta != null) {
                        loadComments(meta)
                    }
                }
        }
    }

    private fun setTrailerPlaybackState(
        isPlaying: Boolean,
        showControls: Boolean,
        hideLogo: Boolean,
        isBackgroundPlaying: Boolean = false
    ) {
        if (!isPlaying && !isBackgroundPlaying) trailerPlayerPool.dropCarry(itemId)
        _uiState.update { state ->
            if (state.isTrailerPlaying == isPlaying &&
                state.isBackgroundTrailerPlaying == isBackgroundPlaying &&
                state.showTrailerControls == showControls &&
                state.hideLogoDuringTrailer == hideLogo
            ) {
                state
            } else {
                state.copy(
                    isTrailerPlaying = isPlaying,
                    isBackgroundTrailerPlaying = isBackgroundPlaying,
                    showTrailerControls = showControls,
                    hideLogoDuringTrailer = hideLogo
                )
            }
        }
    }

    private fun updateNextToWatch(nextToWatch: NextToWatch, source: String, fromData: Boolean) {
        val current = _uiState.value.nextToWatch
        if (!shouldReplaceNextToWatch(current, nextToWatchFromData, nextToWatch, fromData)) {
            if (current == nextToWatch) {
                if (fromData) nextToWatchFromData = true
            } else {
                Log.d(TAG, "nextToWatch $source kept S${current?.nextSeason}E${current?.nextEpisode}, no data for S${nextToWatch.nextSeason}E${nextToWatch.nextEpisode}")
            }
            return
        }
        Log.d(TAG, "nextToWatch $source -> S${nextToWatch.nextSeason}E${nextToWatch.nextEpisode} resume=${nextToWatch.isResume} data=$fromData")
        nextToWatchFromData = fromData
        _uiState.update { state ->
            if (state.nextToWatch == nextToWatch) return@update state
            val nextSeason = nextToWatch.nextSeason
            val meta = state.meta
            val shouldSwitchSeason = seasonSelectionMode == SeasonSelectionMode.FOLLOW_PROGRESS &&
                nextSeason != null &&
                nextSeason != state.selectedSeason &&
                meta != null &&
                state.seasons.contains(nextSeason)
            if (shouldSwitchSeason) {
                state.copy(
                    nextToWatch = nextToWatch,
                    selectedSeason = nextSeason,
                    episodesForSeason = getEpisodesForSeason(meta, nextSeason)
                )
            } else {
                state.copy(nextToWatch = nextToWatch)
            }
        }
    }

    private fun observeTrailerAutoplaySettings() {
        viewModelScope.launch {
            trailerSettingsDataStore.settings.collectLatest { settings ->
                trailerAutoplayEnabled = settings.enabled
                trailerDelayMs = settings.delaySeconds * 1000L
                trailerPlayInBackground = settings.playInBackground
                _uiState.update { state ->
                    if (state.pauseBackgroundTrailerOnScroll == settings.pauseOnScroll) {
                        state
                    } else {
                        state.copy(pauseBackgroundTrailerOnScroll = settings.pauseOnScroll)
                    }
                }
                if (!settings.enabled) {
                    idleTimerJob?.cancel()
                }
            }
        }
    }

    fun onEvent(event: MetaDetailsEvent) {
        when (event) {
            is MetaDetailsEvent.OnSeasonSelected -> selectSeason(event.season)
            is MetaDetailsEvent.OnEpisodeClick -> { /* Navigate to stream */ }
            is MetaDetailsEvent.OnCommentsModeSelected -> selectCommentsMode(event.mode)
            is MetaDetailsEvent.OnCommentsEpisodeSelected -> selectCommentsEpisode(event.video)
            MetaDetailsEvent.OnPlayClick -> handlePlaybackRequested()
            MetaDetailsEvent.OnToggleLibrary -> toggleLibrary()
            MetaDetailsEvent.OnRetry -> loadMeta()
            MetaDetailsEvent.OnRetryComments -> _uiState.value.meta?.let { loadComments(it, forceRefresh = true) }
            MetaDetailsEvent.OnLoadMoreComments -> loadMoreComments()
            is MetaDetailsEvent.OnCommentSelected -> openCommentOverlay(event.review)
            is MetaDetailsEvent.OnAdvanceCommentOverlay -> advanceCommentOverlay(event.direction)
            MetaDetailsEvent.OnDismissCommentOverlay -> dismissCommentOverlay()
            MetaDetailsEvent.OnBackPress -> { /* Handle in screen */ }
            MetaDetailsEvent.OnUserInteraction -> handleUserInteraction()
            MetaDetailsEvent.OnPlayButtonFocused -> handlePlayButtonFocused()
            MetaDetailsEvent.OnTrailerButtonClick -> handleTrailerButtonClick()
            MetaDetailsEvent.OnTrailerEnded -> handleTrailerEnded()
            MetaDetailsEvent.OnTrailerBackPress -> handleTrailerBackPress()
            is MetaDetailsEvent.OnSharedTrailerSelected -> handleSharedTrailerSelected(event.trailer)
            MetaDetailsEvent.OnDismissSharedTrailer -> dismissSharedTrailerOverlay()
            MetaDetailsEvent.OnRetrySharedTrailer -> retrySharedTrailer()
            MetaDetailsEvent.OnToggleMovieWatched -> toggleMovieWatched()
            is MetaDetailsEvent.OnToggleEpisodeWatched -> toggleEpisodeWatched(event.video)
            is MetaDetailsEvent.OnMarkEpisodeRewatched -> markEpisodeRewatched(event.video)
            is MetaDetailsEvent.OnUnmarkEpisodeRewatched -> unmarkEpisodeRewatched(event.video)
            is MetaDetailsEvent.OnMarkSeasonWatched -> markSeasonWatched(event.season)
            is MetaDetailsEvent.OnMarkSeasonUnwatched -> markSeasonUnwatched(event.season)
            is MetaDetailsEvent.OnMarkPreviousEpisodesWatched -> markPreviousEpisodesWatched(event.video)
            is MetaDetailsEvent.OnMarkPreviousSeasonsWatched -> markPreviousSeasonsWatched(event.season)
            MetaDetailsEvent.OnLibraryLongPress -> openListPicker()
            is MetaDetailsEvent.OnPickerMembershipToggled -> togglePickerMembership(event.listKey)
            MetaDetailsEvent.OnPickerSave -> savePickerMembership()
            MetaDetailsEvent.OnPickerDismiss -> dismissListPicker()
            MetaDetailsEvent.OnRemovalConfirmed -> confirmPickerRemoval()
            MetaDetailsEvent.OnRemovalCancelled -> cancelPickerRemoval()
            is MetaDetailsEvent.OnShowMessage -> showMessage(event.message, event.isError)
            MetaDetailsEvent.OnClearMessage -> clearMessage()
            MetaDetailsEvent.OnLifecyclePause -> handleLifecyclePause()
            MetaDetailsEvent.OnLifecycleResume -> handleLifecycleResume()
        }
    }

    private fun observeLibraryState() {
        viewModelScope.launch {
            libraryRepository.sourceMode
                .distinctUntilChanged()
                .collectLatest { sourceMode ->
                    _uiState.update { state ->
                        if (state.librarySourceMode == sourceMode) {
                            state
                        } else {
                            state.copy(librarySourceMode = sourceMode)
                        }
                    }
                }
        }

        viewModelScope.launch {
            libraryRepository.membershipListTabs
                .distinctUntilChanged()
                .collectLatest { tabs ->
                _uiState.update { state ->
                    val selectedMembership = state.pickerMembership
                    val filteredMembership = if (selectedMembership.isEmpty()) {
                        selectedMembership
                    } else {
                        tabs.associate { tab -> tab.key to (selectedMembership[tab.key] == true) }
                    }
                    if (state.libraryListTabs == tabs &&
                        state.pickerMembership == filteredMembership
                    ) {
                        state
                    } else {
                        state.copy(
                            libraryListTabs = tabs,
                            pickerMembership = filteredMembership
                        )
                    }
                }
            }
        }

        // Observe library/watchlist on the *same* (id, type) pair that
        // `toggleLibrary` writes via `meta.toLibraryEntryInput()`. Falling back
        // to navigation (itemId, itemType) until meta loads keeps the button
        // responsive but pre-meta (when toggle is unavailable anyway).
        val canonicalKey = _uiState
            .map { state ->
                val id = state.meta?.id?.takeIf { it.isNotBlank() } ?: itemId
                val type = state.meta?.apiType?.takeIf { it.isNotBlank() } ?: itemType
                id to type
            }
            .distinctUntilChanged()

        viewModelScope.launch {
            canonicalKey
                .flatMapLatest { (id, type) -> libraryRepository.isInLibraryOrAlias(id, type, navigationAlias()) }
                .distinctUntilChanged()
                .collectLatest { inLibrary ->
                    _uiState.update { state ->
                        if (state.isInLibrary == inLibrary) state else state.copy(isInLibrary = inLibrary)
                    }
                }
        }

        viewModelScope.launch {
            canonicalKey
                .flatMapLatest { (id, type) -> libraryRepository.isInWatchlist(itemId = id, itemType = type) }
                .distinctUntilChanged()
                .collectLatest { inWatchlist ->
                    _uiState.update { state ->
                        if (state.isInWatchlist == inWatchlist) state else state.copy(isInWatchlist = inWatchlist)
                    }
                }
        }
    }

    private fun observeWatchProgress() {
        if (itemType.lowercase() == "movie") return
        viewModelScope.launch {
            _effectiveContentId.flatMapLatest { cid ->
                if (itemType.equals("other", ignoreCase = true)) {
                    // For "other" type, videos lack season/episode.
                    // Build progress map by matching video IDs to their
                    // position in the meta video list.
                    episodeSources.resolvedProfile { _ -> watchProgressRepository.allProgress }.map { (profileId, allProgress) ->
                        val meta = _uiState.value.meta
                        val videos = meta?.videos ?: emptyList()
                        val progressByVideoId = allProgress
                            .filter { it.contentId == cid }
                            .associateBy { it.videoId }
                        val result = mutableMapOf<Pair<Int, Int>, WatchProgress>()
                        videos.forEachIndexed { index, video ->
                            val progress = progressByVideoId[video.id]
                            if (progress != null) {
                                // Use synthetic season=1, episode=index+1 as key
                                result[1 to (index + 1)] = progress
                            }
                        }
                        ProfileScoped(profileId, result as Map<Pair<Int, Int>, WatchProgress>)
                    }
                } else {
                    episodeSources.episodeProgress(cid)
                }
            }
                .distinctUntilChanged()
                .flowOn(Dispatchers.Default)
                .collectLatest { (profileId, progressMap) ->
                episodeProgressProfileId = profileId
                _uiState.update { state ->
                    if (state.episodeProgressMap == progressMap) {
                        state
                    } else {
                        state.copy(episodeProgressMap = progressMap)
                    }
                }
                revalidateLocalWatchedEpisodesAgainstActiveProvider(profileId, progressMap)
                // Recalculate next to watch when progress changes
                reevaluateSeriesWatchedBadge()
                calculateNextToWatch()
            }
        }
    }

    private fun observeMovieResumeProgress() {
        if (!itemType.equals("movie", ignoreCase = true)) return

        viewModelScope.launch {
            _effectiveContentId
                .flatMapLatest { contentId -> watchProgressRepository.getProgress(contentId) }
                .distinctUntilChanged()
                .flowOn(Dispatchers.Default)
                .collectLatest { calculateNextToWatch() }
        }
    }

    /**
     * Unmarks [profileId]'s locally watched episodes that the active provider's [providerProgressMap] does not
     * have as completed. [providerProgressMap] was read for [profileId]; nothing runs once another profile is
     * active, so one profile's episodes are never pruned by another profile's provider map.
     */
    private fun revalidateLocalWatchedEpisodesAgainstActiveProvider(
        profileId: Int,
        providerProgressMap: Map<Pair<Int, Int>, WatchProgress>
    ) {
        if (itemType.equals("other", ignoreCase = true)) return
        if (itemType.equals("movie", ignoreCase = true)) return
        if (providerProgressMap.isEmpty()) return
        val hasCompletedEntries = providerProgressMap.values.any { it.isCompleted() }
        if (!hasCompletedEntries) return
        if (profileManager.activeProfileId.value != profileId) return

        viewModelScope.launch(Dispatchers.IO) {
            if (!watchProgressRepository.activeProviderOwnsCompletedHistoryProjection()) return@launch
            if (profileManager.activeProfileId.value != profileId) return@launch

            val contentId = _effectiveContentId.value
            val localWatched = watchedItemsPreferences
                .getWatchedEpisodesForContent(contentId, profileId)
                .first()
            if (profileManager.activeProfileId.value != profileId) return@launch
            if (localWatched.isEmpty()) return@launch
            val loadedProgress = watchProgressRepository.activeProviderLoadedEpisodeProgress(contentId)
                ?: return@launch

            val staleEpisodes = staleLocalWatchedEpisodes(localWatched, providerProgressMap, loadedProgress)

            if (staleEpisodes.isNotEmpty()) {
                Log.d(TAG, "revalidateWatchedEpisodes: pruning ${staleEpisodes.size} stale entries for $contentId")
                watchedItemsPreferences.unmarkAsWatchedBatch(
                    contentId = contentId,
                    episodes = staleEpisodes.toList(),
                    profileId = profileId
                )
            }
        }
    }

    private fun observeWatchedEpisodes() {
        if (itemType.lowercase() == "movie") return
        viewModelScope.launch {
            _effectiveContentId.flatMapLatest { cid ->
                combine(
                    episodeSources.watchedEpisodes(cid),
                    _uiState.map { it.meta?.videos }.distinctUntilChanged(),
                ) { (profileId, episodes), videos ->
                    val (localWatched, progressMap) = episodes
                    val fromProgress = progressMap.filterValues { it.isCompleted() }.keys
                    val merged = (localWatched + fromProgress).toMutableSet()
                    // Remove optimistic unmarks — episodes the user just batch-unmarked
                    // that may still linger in localWatched/fromProgress briefly.
                    merged -= _optimisticUnmarks
                    if (videos.isNullOrEmpty()) return@combine ProfileScoped(profileId, merged as Set<Pair<Int, Int>>)
                    for (video in videos) {
                        val s = video.season ?: continue
                        val e = video.episode ?: continue
                        val key = s to e
                        val watchedByVideoId = watchProgressRepository.isWatchedByVideoId(video.id, e)
                        val isWatched = resolveEpisodeWatchedState(
                            currentlyWatched = key in merged,
                            completedByProgress = key in fromProgress,
                            optimisticallyMarked = key in _optimisticMarks,
                            optimisticallyUnmarked = key in _optimisticUnmarks,
                            watchedByVideoId = watchedByVideoId
                        )
                        if (isWatched) merged += key else merged -= key
                    }
                    ProfileScoped(profileId, merged as Set<Pair<Int, Int>>)
                }
            }
                // With the profile: a switch to a profile with the same episodes still emits.
                .distinctUntilChanged()
                .collectLatest { (profileId, watchedSet) ->
                watchedEpisodesProfileId = profileId
                val previous = _uiState.value.watchedEpisodes
                _uiState.update { state ->
                    if (state.watchedEpisodes == watchedSet) {
                        state
                    } else {
                        state.copy(watchedEpisodes = watchedSet)
                    }
                }
                if (previous != watchedSet) onWatchedEpisodesChangedForServer()
                reevaluateSeriesWatchedBadge()
                calculateNextToWatch()
            }
        }
        // Re-calculate next-to-watch when "furthest episode" preference changes
        viewModelScope.launch {
            layoutPreferenceDataStore.nextUpFromFurthestEpisode
                .collectLatest {
                    calculateNextToWatch()
                }
        }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun observeMovieWatched() {
        if (isSeriesLikeType(itemType)) return
        viewModelScope.launch {
            _effectiveContentId.flatMapLatest { cid ->
                _uiState.map { it.meta?.imdbId?.takeIf { id -> id != cid && id.isNotBlank() } }
                    .distinctUntilChanged()
                    .flatMapLatest { videoId ->
                        watchProgressRepository.isWatched(cid, videoId = videoId)
                    }
            }
                .distinctUntilChanged()
                .collectLatest { watched ->
                _uiState.update { state ->
                    if (state.isMovieWatched == watched) state else state.copy(isMovieWatched = watched)
                }
            }
        }
    }

    private fun observeBlurUnwatchedEpisodes() {
        viewModelScope.launch {
            layoutPreferenceDataStore.blurUnwatchedEpisodes
                .distinctUntilChanged()
                .collectLatest { enabled ->
                _uiState.update { state ->
                    if (state.blurUnwatchedEpisodes == enabled) state else state.copy(blurUnwatchedEpisodes = enabled)
                }
                }
        }
    }

    private fun observeSeasonPostersEnabled() {
        viewModelScope.launch {
            layoutPreferenceDataStore.detailSeasonPostersEnabled
                .distinctUntilChanged()
                .collectLatest { enabled ->
                    _uiState.update { state ->
                        if (state.seasonPostersEnabled == enabled) state else state.copy(seasonPostersEnabled = enabled)
                    }
                }
        }
    }

    private fun observeEpisodeOptionsOverlayStyle() {
        viewModelScope.launch {
            layoutPreferenceDataStore.episodeOptionsOverlayStyle
                .distinctUntilChanged()
                .collectLatest { style ->
                    _uiState.update { state ->
                        if (state.episodeOptionsOverlayStyle == style) {
                            state
                        } else {
                            state.copy(episodeOptionsOverlayStyle = style)
                        }
                    }
                }
        }
    }

    private fun observeEpisodeSynopsisUnderRow() {
        viewModelScope.launch {
            layoutPreferenceDataStore.episodeSynopsisUnderRow
                .distinctUntilChanged()
                .collectLatest { enabled ->
                    _uiState.update { state ->
                        if (state.episodeSynopsisUnderRow == enabled) state else state.copy(episodeSynopsisUnderRow = enabled)
                    }
                }
        }
    }

    private fun observeDetailButtonLabels() {
        viewModelScope.launch {
            layoutPreferenceDataStore.detailButtonLabels
                .distinctUntilChanged()
                .collectLatest { labels ->
                    _uiState.update { state ->
                        if (state.detailButtonLabels == labels) state else state.copy(detailButtonLabels = labels)
                    }
                }
        }
    }

    suspend fun setEpisodeShuffle(settings: com.nuvio.tv.domain.model.EpisodeShuffleSettings): Boolean {
        val meta = uiState.value.meta ?: return false
        val profileId = profileManager.activeProfileId.value
        val previous = uiState.value.episodeShuffle
        return try {
            episodeShuffleStore.save(meta.id, settings, profileId)
            if (profileManager.activeProfileId.value != profileId) return false
            if (previous.enabled != settings.enabled || (settings.enabled && previous.includeWatched != settings.includeWatched)) {
                val message = when {
                    !settings.enabled -> R.string.shuffle_disabled
                    settings.includeWatched -> R.string.shuffle_enabled_all
                    else -> R.string.shuffle_enabled_unwatched
                }
                showMessage(localizedContext.getString(message))
            }
            true
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            showMessage(localizedContext.getString(R.string.shuffle_save_failed), isError = true)
            false
        }
    }

    private fun observeDetailImdbRatingsVisibility() {
        viewModelScope.launch {
            layoutPreferenceDataStore.detailImdbRatingsVisibility
                .distinctUntilChanged()
                .collectLatest { visibility ->
                    _uiState.update { state ->
                        if (state.detailImdbRatingsVisibility == visibility) {
                            state
                        } else {
                            state.copy(detailImdbRatingsVisibility = visibility)
                        }
                    }
                }
        }
    }

    private fun observeOverallRatingsVisibility() {
        viewModelScope.launch {
            layoutPreferenceDataStore.homeImdbRatingsVisibility
                .distinctUntilChanged()
                .collectLatest { visibility ->
                    _uiState.update { state ->
                        if (state.overallRatingsVisibility == visibility) {
                            state
                        } else {
                            state.copy(overallRatingsVisibility = visibility)
                        }
                    }
                }
        }
    }

    private fun observeRelatedWatchedStatus() {
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(
                watchProgressRepository.observeWatchedMovieIds(),
                watchedSeriesStateHolder.fullyWatchedSeriesIds
            ) { movieIds, seriesIds ->
                buildMap {
                    movieIds.forEach { id -> put("${id}|movie", true) }
                    seriesIds.forEach { id -> put("${id}|series", true) }
                }
            }.distinctUntilChanged().collect { status ->
                _uiState.update { state ->
                    if (state.relatedWatchedStatus == status) state else state.copy(relatedWatchedStatus = status)
                }
            }
        }
    }

    private fun observeShowFullReleaseDate() {
        viewModelScope.launch {
            layoutPreferenceDataStore.showFullReleaseDate
                .distinctUntilChanged()
                .collectLatest { enabled ->
                _uiState.update { state ->
                    if (state.showFullReleaseDate == enabled) state else state.copy(showFullReleaseDate = enabled)
                }
            }
        }
    }

    fun onHeroPresented(token: Int) {
        com.nuvio.tv.core.performance.DetailEntryTrace.mark("hero_ack")
        presentationGate.acknowledge(token)
    }
    fun onSecondaryContentRequested() {
        presentationGate.requestSecondary()
        secondaryContentReady.value = true
    }

    private suspend fun awaitHeroPresentation() {
        val token = presentationGate.begin()
        _uiState.update { it.copy(heroPresentationToken = token) }
        presentationGate.awaitPresentation()
    }

    private fun loadMeta() {
        metaLoadJob?.cancel()
        secondaryContentReady.value = false
        metaLoadJob = viewModelScope.launch {
            // Metadata timing instrument. Grep anchor: MetaTiming. metaLoadStartMs
            // is read in applyMetaWithEnrichment (always the next step on the
            // meta) to measure addon-meta-ready, enrich and total text-ready
            // latency. Logging only.
            metaLoadStartMs = android.os.SystemClock.elapsedRealtime()
            addonUrlsAtLoad = currentAddonUrls()
            cancelCommentsRequests()
            val mdbListSettings = mdbListSettingsDataStore.settings.first()
            mdbListSettingsAtLoad = mdbListSettings
            val isMdbListActive = mdbListRepository.isAvailable(mdbListSettings)
            _uiState.update {
                it.copy(
                    isLoading = true,
                    error = null,
                    episodeImdbRatings = emptyMap(),
                    isEpisodeRatingsLoading = false,
                    episodeRatingsError = null,
                    mdbListRatings = null,
                    tmdbRating = null,
                    moreLikeThis = emptyList(),
                    moreLikeThisSource = null,
                    collection = emptyList(),
                    collectionName = null,
                    comments = emptyList(),
                    commentsCurrentPage = 0,
                    commentsPageCount = 0,
                    isCommentsLoading = false,
                    isCommentsLoadingMore = false,
                    commentsError = null,
                    shouldShowCommentsSection = false,
                    commentsMode = CommentsMode.TITLE,
                    commentsEpisodeTarget = null,
                    selectedComment = null,
                    isSharedTrailerOverlayVisible = false,
                    isSharedTrailerLoading = false,
                    sharedTrailerUrl = null,
                    sharedTrailerAudioUrl = null,
                    sharedTrailerErrorMessage = null,
                    selectedSharedTrailer = null
                ).withRatingSettings(isMdbListActive, mdbListSettings)
            }

            tmdbEpisodesLoading = false
            val metaLookupId = resolveMetaLookupId(itemId = itemId, itemType = itemType)
            // Update effective content ID as early as possible so watch-progress
            // observers use the canonical (usually IMDB) ID, not the navigation ID.
            if (metaLookupId != itemId) {
                _effectiveContentId.value = metaLookupId
            }
            val preferExternal = layoutPreferenceDataStore.preferExternalMetaAddonDetail.first()

            if (preferExternal) {
                // 1) Try meta addons first
                metaRepository.getMetaFromAllAddons(type = itemType, id = metaLookupId).flowOn(MetaCaller(TITLE_PAGE_META_CALLER)).collect { result ->
                    when (result) {
                        is NetworkResult.Success -> {
                            applyMetaWithEnrichment(result.data)
                        }
                        is NetworkResult.Error -> {
                            // 2) Fallback: try originating addon if meta addons failed
                            val preferred = preferredAddonBaseUrl?.takeIf { it.isNotBlank() }
                            val preferredMeta: Meta? = preferred?.let { baseUrl ->
                                when (val fallbackResult = metaRepository.getMeta(addonBaseUrl = baseUrl, type = itemType, id = metaLookupId)
                                    .first { it !is NetworkResult.Loading }) {
                                    is NetworkResult.Success -> fallbackResult.data
                                    else -> null
                                }
                            }

                            if (preferredMeta != null) {
                                applyMetaWithEnrichment(preferredMeta)
                            } else if (tryApplyTmdbFallbackMeta(metaLookupId)) {
                                Unit
                            } else {
                                val errorMsg = buildMetaLoadErrorMessage(result.message, metaLookupId)
                                _uiState.update { it.copy(isLoading = false, error = errorMsg) }
                                retryWhenAddonsChange()
                            }
                        }
                        NetworkResult.Loading -> {
                            _uiState.update { it.copy(isLoading = true) }
                        }
                    }
                }
            } else {
                // Original: prefer catalog addon
                val preferred = preferredAddonBaseUrl?.takeIf { it.isNotBlank() }
                val preferredMeta: Meta? = preferred?.let { baseUrl ->
                    when (val result = metaRepository.getMeta(addonBaseUrl = baseUrl, type = itemType, id = metaLookupId)
                        .first { it !is NetworkResult.Loading }) {
                        is NetworkResult.Success -> result.data
                        else -> null
                    }
                }

                if (preferredMeta != null) {
                    val needsEpisodes = com.nuvio.tv.domain.model.isSeriesLikeType(preferredMeta.apiType, includeAnime = false) &&
                        !preferredMeta.hasNumberedEpisodes()
                    kotlinx.coroutines.coroutineScope {
                        val episodeLookup = if (needsEpisodes) {
                            async {
                                try {
                                    (metaRepository.getMetaFromAllAddons(type = itemType, id = metaLookupId)
                                        .flowOn(MetaCaller(TITLE_PAGE_META_CALLER))
                                        .first { it !is NetworkResult.Loading } as? NetworkResult.Success)
                                        ?.data?.takeIf { it.hasNumberedEpisodes() }
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    null
                                }
                            }
                        } else null
                        applyMetaWithEnrichment(preferredMeta)
                        episodeLookup?.await()?.let { withEpisodes ->
                            val shown = _uiState.value.meta
                            if (shown != null && shown.id == preferredMeta.id && !shown.hasNumberedEpisodes()) {
                                val merged = shown.withEpisodesFrom(withEpisodes)
                                publishMetaToUi(merged)
                                refreshNextToWatchFromSnapshot(merged, "meta")
                            }
                        }
                    }
                } else {
                    metaRepository.getMetaFromAllAddons(type = itemType, id = metaLookupId).flowOn(MetaCaller(TITLE_PAGE_META_CALLER)).collect { result ->
                        when (result) {
                            is NetworkResult.Success -> applyMetaWithEnrichment(result.data)
                            is NetworkResult.Error -> {
                                if (!tryApplyTmdbFallbackMeta(metaLookupId)) {
                                    val errorMsg = buildMetaLoadErrorMessage(result.message, metaLookupId)
                                    _uiState.update { it.copy(isLoading = false, error = errorMsg) }
                                    retryWhenAddonsChange()
                                }
                            }
                            NetworkResult.Loading -> {
                                _uiState.update { it.copy(isLoading = true) }
                            }
                        }
                    }
                }
            }
        }
    }

    /** [contentId] is the IMDb id when one is known: most sources know a title only by that. */
    private suspend fun tryApplyTmdbFallbackMeta(contentId: String): Boolean {
        val target = tmdbFallbackTarget(itemId, itemType, currentAddonUrls().isNotEmpty(), tmdbService) ?: return false
        val tmdbId = target.tmdbId
        val apiType = target.apiType
        val type = ContentType.fromString(apiType)
        val settings = tmdbSettingsDataStore.settings.first()
        val isShow = type == ContentType.SERIES || type == ContentType.TV
        tmdbEpisodesLoading = isShow
        val enrichment = tmdbMetadataService.fetchEnrichment(
            tmdbId = tmdbId.toString(),
            contentType = type,
            language = settings.language,
            onHeroReady = { hero ->
                withContext(Dispatchers.Main.immediate) {
                    publishMetaToUi(Meta(
                        id = contentId, type = type, rawType = apiType,
                        name = hero.title ?: context.getString(R.string.detail_tmdb_fallback_title, tmdbId),
                        poster = hero.poster, posterShape = com.nuvio.tv.domain.model.PosterShape.POSTER,
                        background = hero.backdrop, logo = hero.logo, description = hero.description,
                        releaseInfo = hero.releaseInfo, imdbRating = hero.rating?.toFloat(),
                        genres = hero.genres, runtime = hero.runtimeMinutes?.toString(),
                        director = emptyList(), cast = emptyList(), videos = emptyList(),
                        country = null, awards = null, language = null, links = emptyList()
                    ))
                    awaitHeroPresentation()
                    secondaryContentReady.value = true
                }
            }
        )
        if (enrichment == null) {
            tmdbEpisodesLoading = false
            return false
        }
        val videos = if (isShow) {
            tmdbFallbackEpisodes(
                contentId = contentId,
                episodes = tmdbMetadataService.fetchEpisodeEnrichment(tmdbId.toString(), enrichment.seasonNumbers, settings.language),
                episodeLabel = localizedContext.getString(R.string.episodes_episode)
            )
        } else emptyList()
        if (videos.isEmpty()) tmdbEpisodesLoading = false
        val meta = Meta(
            id = contentId,
            type = type,
            rawType = apiType,
            name = enrichment.localizedTitle ?: enrichment.originalTitle
                ?: context.getString(R.string.detail_tmdb_fallback_title, tmdbId),
            poster = enrichment.poster,
            posterShape = com.nuvio.tv.domain.model.PosterShape.POSTER,
            background = enrichment.backdrop,
            logo = enrichment.logo,
            description = enrichment.description,
            releaseInfo = enrichment.releaseInfo,
            status = enrichment.status,
            imdbRating = enrichment.rating?.toFloat(),
            genres = enrichment.genres,
            runtime = enrichment.runtimeMinutes?.toString(),
            director = enrichment.director,
            writer = enrichment.writer,
            cast = enrichment.castMembers.map { it.name },
            castMembers = enrichment.castMembers,
            videos = videos,
            productionCompanies = enrichment.productionCompanies,
            networks = enrichment.networks,
            ageRating = enrichment.ageRating,
            country = enrichment.countries?.joinToString(", "),
            awards = null,
            language = enrichment.language,
            links = emptyList(),
            // Honor the "Disable Trailers in TMDB Enrichment" toggle even on
            // this synthetic fallback meta (issue #1647). The main enrichment
            // merge at the bottom of applyMetaWithEnrichment already gates on
            // settings.useTrailers; without the same gate here, the fallback
            // path would smuggle TMDB trailers in unconditionally.
            trailers = if (settings.useTrailers) enrichment.trailers else emptyList()
        )
        applyMetaWithEnrichment(meta)
        return true
    }

    private suspend fun resolveMetaLookupId(itemId: String, itemType: String): String {
        val raw = itemId.trim()
        if (!raw.startsWith("tmdb:", ignoreCase = true)) return raw

        val tmdbNumericId = raw
            .substringAfter(':', missingDelimiterValue = "")
            .substringBefore(':')
            .toIntOrNull()
            ?: return raw

        // Use a short timeout so a blocked TMDB API doesn't stall the detail screen.
        return kotlinx.coroutines.withTimeoutOrNull(5_000L) {
            tmdbService.tmdbToImdb(tmdbNumericId, itemType)
        }
            ?.takeIf { it.isNotBlank() }
            ?: raw
    }

    /** Opened before the addons finished loading (start-up, profile switch): try again once they arrive. */
    private fun retryWhenAddonsChange() {
        if (addonRetryJob?.isActive == true) return
        addonRetryJob = viewModelScope.launch {
            val before = addonUrlsAtLoad ?: currentAddonUrls()
            val addonUrls = addonRepository.getInstalledAddons().map { addons -> addons.enabledAddons().map { it.baseUrl } }
            withTimeoutOrNull(ADDON_RETRY_WINDOW_MS) { addonUrls.first { it != before } } ?: return@launch
            if (_uiState.value.error != null) loadMeta()
        }
    }

    private suspend fun currentAddonUrls(): List<String> =
        addonRepository.getInstalledAddons().first().enabledAddons().map { it.baseUrl }

    private fun buildMetaLoadErrorMessage(originalMessage: String?, lookupId: String): String {
        val base = originalMessage ?: "Failed to load metadata"
        return "$base\n\nID: $lookupId"
    }

    /**
     * Render-raw-first: publishes meta to the UI state only, the
     * part that makes the details screen appear. Split out of applyMeta so the
     * raw addon meta can be painted immediately, before the ~900ms TMDB
     * enrichment, then re-published (with backdrop/logo/etc.) on the enriched
     * pass. Side effects run once, on the enriched applyMeta below.
     */
    private fun publishMetaToUi(addonMeta: Meta, cachedMdbListRatings: CachedMdbListRatings? = null) {
        com.nuvio.tv.core.performance.DetailEntryTrace.mark("metadata_publish")
        val meta = calendarComingUp.withEarlierReleases(addonMeta)
        adoptEffectiveContentId(meta)

        val seasons = if (meta.apiType.equals("tv", ignoreCase = true)) {
            meta.videos
                .filter { it.season != null || it.episode != null }
                .map { it.season ?: 0 }
                .distinct()
                .sorted()
        } else {
            meta.videos
                .mapNotNull { it.season }
                .distinct()
                .sorted()
                .ifEmpty {
                    // For "other" type content videos lack season/episode numbers.
                    // Treat them as a single virtual season so the episodes UI can display them.
                    if (meta.videos.isNotEmpty()) listOf(1) else emptyList()
                }
        }

        val defaultEpisodeSeason = findPreferredDefaultEpisode(meta)?.season
        // Prefer addon-specified default episode season, otherwise first regular season (> 0), fallback to season 0 (specials)
        val selectedSeason = defaultEpisodeSeason
            ?.takeIf { it in seasons }
            ?: seasons.firstOrNull { it > 0 }
            ?: seasons.firstOrNull()
            ?: 1
        val episodesForSeason = getEpisodesForSeason(meta, selectedSeason)

        _uiState.update {
            // If nextToWatch already set a season (from pre-computed remap), prefer it
            // over the default season selection.
            val effectiveSeason = it.nextToWatch?.nextSeason
                ?.takeIf { s -> s in seasons }
                ?: selectedSeason
            val effectiveEpisodes = if (effectiveSeason != selectedSeason) {
                getEpisodesForSeason(meta, effectiveSeason)
            } else {
                episodesForSeason
            }
            it.copy(
                isLoading = false,
                meta = meta,
                seasons = seasons,
                selectedSeason = effectiveSeason,
                episodesForSeason = effectiveEpisodes,
                error = null,
                commentsEpisodeTarget = null,
                shouldShowCommentsSection = traktCommentsEnabled && traktAuthenticated && supportsComments(meta),
                mdbListRatings = cachedMdbListRatings?.ratings ?: it.mdbListRatings,
                mdbListRatingOrder = cachedMdbListRatings?.order ?: it.mdbListRatingOrder,
            )
        }

    }

    // Update the effective content ID so watch-progress observers pick up
    // the canonical ID (e.g. IMDB "tt0396375") instead of the navigation ID
    // (which may be "tmdb:13836").  Don't downgrade from an IMDB ID to a
    // less canonical one (e.g. tmdb:): Trakt stores progress under IMDB.
    private fun adoptEffectiveContentId(meta: Meta) {
        if (meta.id.isNotBlank() && meta.id != itemId) {
            val currentIsImdb = _effectiveContentId.value.startsWith("tt")
            val newIsImdb = meta.id.startsWith("tt")
            if (!currentIsImdb || newIsImdb) {
                _effectiveContentId.value = meta.id
            }
        }
    }

    /** An enrichment already in memory, so a title opened again shows its TMDB text with the first frame. */
    private fun cachedEnrichmentFor(meta: Meta, settings: TmdbSettings): TmdbEnrichment? {
        if (!settings.enabled) return null
        val contentType = resolveTmdbContentType(meta)
        val lookupType = contentType.toApiString()
        val tmdbId = tmdbService.peekTmdbId(meta.id, lookupType, fallbackImdbId = meta.imdbId)
            ?: tmdbService.peekTmdbId(itemId, itemType, fallbackImdbId = meta.imdbId)
            ?: return null
        return tmdbMetadataService.peekEnrichment(tmdbId, contentType, settings.language)
    }

    private fun applyMeta(meta: Meta, cachedMdbListRatings: CachedMdbListRatings? = null) {
        publishMetaToUi(meta, cachedMdbListRatings)
        // Calculate next to watch after meta is loaded
        reevaluateSeriesWatchedBadge()
        calculateNextToWatch()

        // Start fetching trailer after meta is loaded
        trailerPlaybackRetriedAt.clear()
        refreshTrailerForMeta(meta)

        if (traktCommentsEnabled && traktAuthenticated && supportsComments(meta)) {
            loadComments(meta)
        }
    }

    private var heroTextWaitJob: Job? = null

    /** A first open shows its text once TMDB answers, or after a short wait with the add-on's text. */
    private fun releaseHeroTextAfterWait() {
        heroTextWaitJob?.cancel()
        heroTextWaitJob = viewModelScope.launch {
            delay(HERO_TEXT_WAIT_MS)
            _uiState.update { if (it.heroTextHeld) it.copy(heroTextHeld = false) else it }
        }
    }

    /** Metadata timing instrument (grep anchor: MetaTiming). Set in loadMeta. */
    @Volatile
    private var metaLoadStartMs: Long = 0L

    private suspend fun applyMetaWithEnrichment(meta: Meta) {
        // Addon text is published first; TMDB hero artwork is published separately
        // before supplementary enrichment. META_APPLY records the final enriched state.
        android.util.Log.i(
            "MetaTiming",
            "META_FETCH ms=${android.os.SystemClock.elapsedRealtime() - metaLoadStartMs} id=${meta.id}"
        )
        // Home rows usually fetched this title's ratings already. Showing them with the first frame avoids a
        // second layout and draw of the hero when they would land a moment later, which froze a playing trailer.
        val earlyMdbListRatings = if (isServerItem) null else cachedMdbListRatings(meta)
        // The Play label and the season are settled before the first frame, so neither changes as it draws.
        adoptEffectiveContentId(meta)
        refreshNextToWatchFromSnapshot(meta, "meta")
        val tmdbSettings = if (isServerItem) null else tmdbSettingsDataStore.settings.first()
        val cachedEnrichment = tmdbSettings?.let { cachedEnrichmentFor(meta, it) }
        val textComesFromTmdb = tmdbSettings?.enabled == true && tmdbSettings.useBasicInfo && cachedEnrichment == null
        val textWaitsForTmdb = textComesFromTmdb && homeDescription == null
        // Everything that decides which rows the hero has is known before its first frame.
        val sourceRow = playerSettingsDataStore.playerSettings.first()
            .let { heroSourceRowFor(it.speculativeStreamSearchEnabled, it.streamAutoPlayMode, it.showSourceLineBadges) }
        _uiState.update {
            it.copy(
                heroTextHeld = textWaitsForTmdb,
                heroSourceRow = sourceRow,
                tmdbRating = cachedEnrichment?.rating?.takeIf { tmdbSettings?.useBasicInfo == true }?.toFloat() ?: it.tmdbRating
            )
        }
        val firstMeta = if (cachedEnrichment != null && tmdbSettings != null) {
            mergeEnrichment(meta, cachedEnrichment, tmdbSettings, isSeriesLikeType(meta.apiType)).orOpeningText(homeDescription)
        } else if (textComesFromTmdb && homeDescription != null) {
            meta.copy(description = homeDescription)
        } else meta.orOpeningText(homeDescription)
        publishMetaToUi(firstMeta, earlyMdbListRatings)
        if (textWaitsForTmdb) releaseHeroTextAfterWait()
        // Queue now, but the job waits for hero readiness (or explicit Down navigation).
        if (!isServerItem) loadMoreLikeThisAsync(meta)
        awaitHeroPresentation()
        loadServerEpisodeStates(meta)
        loadParentalGuide(meta)
        fetchTrailerUrl()
        // Existing episodes/cast can appear with the hero; remote enrichment must not hold them back.
        secondaryContentReady.value = true
        // Retain the early best-source head start, after the first hero frame.
        launchEarlyStreamPrefetch(meta)
        val enrichT0 = android.os.SystemClock.elapsedRealtime()
        val enriched = (if (isServerItem) meta else enrichMeta(meta)).orOpeningText(homeDescription)
        secondaryContentReady.value = true
        android.util.Log.i(
            "MetaTiming",
            "META_ENRICH ms=${android.os.SystemClock.elapsedRealtime() - enrichT0} " +
                "thread=${Thread.currentThread().name}"
        )

        // Pre-compute nextToWatch before applyMeta so the PlayButton text is stable
        // from the first composition. This prevents focus invalidation from late recomposition.
        refreshNextToWatchFromSnapshot(enriched, "enriched")

        android.util.Log.i(
            "MetaTiming",
            "META_APPLY total_ms=${android.os.SystemClock.elapsedRealtime() - metaLoadStartMs}"
        )
        viewModelScope.launch {
            healthStore.record(
                AddonHealthStore.METADATA_KEY,
                HealthOutcome.SUCCESS,
                android.os.SystemClock.elapsedRealtime() - metaLoadStartMs
            )
        }
        val cachedMdbListRatings = if (isServerItem) null else cachedMdbListRatings(enriched) ?: earlyMdbListRatings
        applyMeta(enriched, cachedMdbListRatings)
        heroTextWaitJob?.cancel()
        _uiState.update { it.copy(heroTextHeld = false) }
        // Remote-progress correctness: the local read above can
        // land before the remote provider (Simkl/Trakt) has finished its initial
        // sync, seeding an empty progress map and a wrong "Play S1E1" instead of
        // "Resume". First paint stays fast (above); once remote signals loaded we
        // refine from the observed state. updateNextToWatch no-ops when the value is
        // unchanged, so this is free on the common local-only path.
        viewModelScope.launch {
            // The resolved profile's own progress provider, not one left from the default or previous profile.
            profileManager.activeProfileReady.first { it }
            profileManager.activeProfileId
                .flatMapLatest { profileId -> watchProgressRepository.observeRemoteProgressLoaded(profileId) }
                .first { it }
            withTimeoutOrNull(150L) {
                _uiState.first { it.episodeProgressMap.isNotEmpty() || it.watchedEpisodes.isNotEmpty() }
            }
            refreshNextToWatchFromSnapshot(enriched, "remote_refine")
        }
        loadParentalGuide(enriched)
        if (isServerItem) return
        // Episode ratings and MDBList are independent — launch both without waiting.
        loadEpisodeRatingsAsync(enriched)
        if (cachedMdbListRatings == null) viewModelScope.launch { loadMDBListRatings(enriched) }
    }

    private fun loadComments(meta: Meta, forceRefresh: Boolean = false) {
        if (!traktCommentsEnabled || !traktAuthenticated || !supportsComments(meta)) {
            cancelCommentsRequests()
            _uiState.update { state ->
                state.copy(
                    comments = emptyList(),
                    commentsCurrentPage = 0,
                    commentsPageCount = 0,
                    isCommentsLoading = false,
                    isCommentsLoadingMore = false,
                    commentsError = null,
                    shouldShowCommentsSection = false,
                    commentsMode = CommentsMode.TITLE,
                    commentsEpisodeTarget = null,
                    selectedComment = null
                )
            }
            return
        }

        commentsJob?.cancel()
        commentsLoadMoreJob?.cancel()
        commentsJob = viewModelScope.launch {
            secondaryContentReady.first { it }
            presentationGate.awaitQuietPeriod(300L)
            _uiState.update { state ->
                if (state.meta == null || state.meta.id != meta.id) {
                    state
                } else {
                    state.copy(
                        comments = emptyList(),
                        commentsCurrentPage = 0,
                        commentsPageCount = 0,
                        isCommentsLoading = true,
                        isCommentsLoadingMore = false,
                        commentsError = null,
                        shouldShowCommentsSection = true,
                        selectedComment = if (forceRefresh) null else state.selectedComment
                    )
                }
            }

            try {
                val page = traktCommentsService.getCommentsPage(
                    meta = meta,
                    fallbackItemId = itemId,
                    fallbackItemType = itemType,
                    targetEpisode = currentCommentsEpisodeTarget(meta),
                    page = 1,
                    forceRefresh = forceRefresh
                )

                _uiState.update { state ->
                    if (state.meta == null || state.meta.id != meta.id) {
                        state
                    } else {
                        state.copy(
                            comments = page.items,
                            commentsCurrentPage = page.currentPage,
                            commentsPageCount = page.pageCount,
                            isCommentsLoading = false,
                            isCommentsLoadingMore = false,
                            commentsError = null,
                            shouldShowCommentsSection = true,
                            selectedComment = state.selectedComment?.let { selected ->
                                page.items.firstOrNull { it.id == selected.id }
                            }
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to load Trakt comments for ${meta.id}: ${error.message}")
                _uiState.update { state ->
                    if (state.meta == null || state.meta.id != meta.id) {
                        state
                    } else {
                        state.copy(
                            comments = emptyList(),
                            commentsCurrentPage = 0,
                            commentsPageCount = 0,
                            isCommentsLoading = false,
                            isCommentsLoadingMore = false,
                            commentsError = localizedContext.getString(R.string.detail_comments_error),
                            shouldShowCommentsSection = true
                        )
                    }
                }
            }
        }
    }

    private fun supportsComments(meta: Meta?): Boolean {
        if (meta == null || isServerItem) return false
        return when (meta.type) {
            ContentType.MOVIE -> true
            ContentType.SERIES, ContentType.TV -> true
            else -> meta.apiType in listOf("movie", "series", "tv", "show")
        }
    }

    private fun loadMoreComments(selectNextAfterLoad: Boolean = false) {
        val state = _uiState.value
        val meta = state.meta ?: return
        if (!traktCommentsEnabled || !traktAuthenticated || !supportsComments(meta)) return
        if (state.isCommentsLoading || state.isCommentsLoadingMore || state.commentsCurrentPage == 0) return
        if (state.commentsPageCount > 0 && state.commentsCurrentPage >= state.commentsPageCount) return

        val nextPage = state.commentsCurrentPage + 1
        val currentLastCommentId = state.comments.lastOrNull()?.id
        val selectedCommentId = state.selectedComment?.id

        commentsLoadMoreJob?.cancel()
        commentsLoadMoreJob = viewModelScope.launch {
            _uiState.update { current ->
                if (current.meta?.id != meta.id) current else current.copy(isCommentsLoadingMore = true)
            }

            try {
                val page = traktCommentsService.getCommentsPage(
                    meta = meta,
                    fallbackItemId = itemId,
                    fallbackItemType = itemType,
                    targetEpisode = currentCommentsEpisodeTarget(meta),
                    page = nextPage
                )

                _uiState.update { current ->
                    if (current.meta?.id != meta.id) {
                        current
                    } else {
                        val appended = page.items.filterNot { fetched ->
                            current.comments.any { existing -> existing.id == fetched.id }
                        }
                        val updatedComments = current.comments + appended
                        val shouldAdvanceSelection =
                            selectNextAfterLoad &&
                                current.selectedComment?.id == selectedCommentId &&
                                current.selectedComment?.id == currentLastCommentId &&
                                appended.isNotEmpty()

                        current.copy(
                            comments = updatedComments,
                            commentsCurrentPage = maxOf(current.commentsCurrentPage, page.currentPage),
                            commentsPageCount = maxOf(current.commentsPageCount, page.pageCount),
                            isCommentsLoadingMore = false,
                            commentsError = null,
                            selectedComment = if (shouldAdvanceSelection) appended.first() else current.selectedComment
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to load more Trakt comments for ${meta.id}: ${error.message}")
                _uiState.update { current ->
                    if (current.meta?.id != meta.id) current else current.copy(isCommentsLoadingMore = false)
                }
            }
        }
    }

    private fun openCommentOverlay(review: TraktCommentReview) {
        _uiState.update { state ->
            state.copy(selectedComment = review)
        }
    }

    private fun advanceCommentOverlay(direction: Int) {
        if (direction == 0) return
        val state = _uiState.value
        val selected = state.selectedComment ?: return
        val selectedIndex = state.comments.indexOfFirst { it.id == selected.id }
        if (selectedIndex < 0) return

        val targetIndex = selectedIndex + direction
        if (targetIndex in state.comments.indices) {
            _uiState.update { current ->
                if (current.selectedComment?.id != selected.id) {
                    current
                } else {
                    current.copy(selectedComment = current.comments.getOrNull(targetIndex) ?: current.selectedComment)
                }
            }
            return
        }

        if (direction > 0) {
            loadMoreComments(selectNextAfterLoad = true)
        }
    }

    private fun dismissCommentOverlay() {
        _uiState.update { state ->
            state.copy(selectedComment = null)
        }
    }

    private fun cancelCommentsRequests() {
        commentsJob?.cancel()
        commentsLoadMoreJob?.cancel()
    }

    private fun loadMoreLikeThisAsync(meta: Meta) {
        moreLikeThisJob?.cancel()
        moreLikeThisJob = viewModelScope.launch {
            secondaryContentReady.first { it }
            presentationGate.awaitQuietPeriod(150L)
            val source = when {
                shouldLoadSimklMoreLikeThis() -> MoreLikeThisSource.SIMKL
                moreLikeThisSourcePreference == com.nuvio.tv.data.local.MoreLikeThisSourcePreference.WETRAKR &&
                    weTrakrRelatedService.isAvailable() -> MoreLikeThisSource.WETRAKR
                shouldLoadTraktMoreLikeThis(meta) -> MoreLikeThisSource.TRAKT
                else -> {
                    val settings = tmdbSettingsDataStore.settings.first()
                    if (!shouldLoadMoreLikeThis(settings)) {
                        _uiState.update { it.copy(moreLikeThis = emptyList(), moreLikeThisSource = null) }
                        return@launch
                    }
                    MoreLikeThisSource.TMDB
                }
            }

            val rawRecommendations = when (source) {
                MoreLikeThisSource.TRAKT -> {
                    runCatching {
                        traktRelatedService.getRelated(
                            meta = meta,
                            fallbackItemId = itemId,
                            fallbackItemType = itemType
                        )
                    }.getOrElse {
                        Log.w(TAG, "Failed to load Trakt related titles for ${meta.id}: ${it.message}")
                        emptyList()
                    }
                }

                MoreLikeThisSource.WETRAKR -> {
                    runCatching {
                        weTrakrRelatedService.getRelated(meta, fallbackItemId = itemId)
                    }.getOrElse {
                        Log.w(TAG, "Failed to load WeTrakr related titles for ${meta.id}: ${it.message}")
                        emptyList()
                    }
                }

                MoreLikeThisSource.SIMKL -> {
                    runCatching {
                        simklRelatedService.getRelated(
                            meta = meta,
                            fallbackItemId = itemId,
                            fallbackItemType = itemType
                        )
                    }.getOrElse {
                        Log.w(TAG, "Failed to load Simkl related titles for ${meta.id}: ${it.message}")
                        emptyList()
                    }
                }

                MoreLikeThisSource.TMDB -> {
                    val settings = tmdbSettingsDataStore.settings.first()
                    val tmdbContentType = resolveTmdbContentType(meta)
                    val tmdbLookupType = tmdbContentType.toApiString()
                    val tmdbId = tmdbService.ensureTmdbId(meta.id, tmdbLookupType, fallbackImdbId = meta.imdbId)
                        ?: tmdbService.ensureTmdbId(itemId, itemType, fallbackImdbId = meta.imdbId)
                    if (tmdbId.isNullOrBlank()) {
                        _uiState.update { it.copy(moreLikeThis = emptyList(), moreLikeThisSource = null) }
                        return@launch
                    }

                    runCatching {
                        tmdbMetadataService.fetchMoreLikeThis(
                            tmdbId = tmdbId,
                            contentType = tmdbContentType,
                            language = settings.language
                        )
                    }.getOrElse {
                        Log.w(TAG, "Failed to load More like this for ${meta.id}: ${it.message}")
                        emptyList()
                    }
                }
            }

            val pattern = layoutPreferenceDataStore.customPosterUrlPattern.first()
            val enabledScreens = layoutPreferenceDataStore.customPosterEnabledScreens.first()
            val recommendations = if (hideUnreleasedContent) {
                val today = LocalDate.now()
                rawRecommendations.filterNot { it.isUnreleased(today) }
            } else {
                rawRecommendations
            }.withCustomPosterUrls(
                com.nuvio.tv.core.poster.patternForScreen(pattern, com.nuvio.tv.core.poster.CustomPosterScreen.DETAILS, enabledScreens)
            )

            _uiState.update { state ->
                if (state.meta == null || state.meta.id == meta.id) {
                    state.copy(
                        moreLikeThis = recommendations,
                        moreLikeThisSource = source.takeIf { recommendations.isNotEmpty() }
                    )
                } else {
                    state
                }
            }

            if (source != MoreLikeThisSource.TMDB && recommendations.isNotEmpty()) {
                translateMoreLikeThisTitles(meta.id, recommendations)
            }
        }
    }

    private suspend fun translateMoreLikeThisTitles(metaId: String, shown: List<com.nuvio.tv.domain.model.MetaPreview>) {
        val language = com.nuvio.tv.core.tmdb.LocalizedTitleLookup.wantedLanguage(
            tmdbSettingsDataStore.settings.first().language,
            com.nuvio.tv.core.player.BufferSizing.isOneGbBox(context)
        ) ?: return
        val translated = localizedTitleLookup.translate(shown, language)
        if (translated == shown) return
        _uiState.update { state ->
            if ((state.meta == null || state.meta.id == metaId) && state.moreLikeThis == shown) state.copy(moreLikeThis = translated) else state
        }
    }

    private fun shouldLoadMoreLikeThis(settings: TmdbSettings): Boolean {
        return settings.enabled && settings.useMoreLikeThis
    }

    private fun shouldLoadTraktMoreLikeThis(meta: Meta): Boolean {
        if (!traktAuthenticated) return false
        if (moreLikeThisSourcePreference != com.nuvio.tv.data.local.MoreLikeThisSourcePreference.TRAKT) return false
        return when (meta.type) {
            ContentType.MOVIE -> true
            ContentType.SERIES, ContentType.TV -> true
            else -> meta.apiType in listOf("movie", "series", "tv", "show")
        }
    }

    private fun shouldLoadSimklMoreLikeThis(): Boolean {
        if (moreLikeThisSourcePreference != com.nuvio.tv.data.local.MoreLikeThisSourcePreference.SIMKL) return false
        return simklAuthRepository.state.value.isAuthenticated
    }

    private fun loadCollectionAsync(collectionId: Int, collectionName: String?, settings: TmdbSettings) {
        collectionJob?.cancel()
        collectionJob = viewModelScope.launch {
            if (!settings.enabled || !settings.useCollections) {
                _uiState.update { it.copy(collection = emptyList(), collectionName = null) }
                return@launch
            }

            val collection = runCatching {
                tmdbMetadataService.fetchMovieCollection(
                    collectionId = collectionId,
                    language = settings.language
                )
            }.getOrElse {
                Log.w(TAG, "Failed to load collection $collectionId: ${it.message}")
                TmdbMovieCollection(name = null, items = emptyList())
            }

            val collectionPattern = layoutPreferenceDataStore.customPosterUrlPattern.first()
            val collectionEnabledScreens = layoutPreferenceDataStore.customPosterEnabledScreens.first()
            val filteredItems = if (hideUnreleasedContent) {
                val today = LocalDate.now()
                collection.items.filterNot { it.isUnreleased(today) }
            } else {
                collection.items
            }.withCustomPosterUrls(
                com.nuvio.tv.core.poster.patternForScreen(collectionPattern, com.nuvio.tv.core.poster.CustomPosterScreen.DETAILS, collectionEnabledScreens)
            )

            _uiState.update { state ->
                state.copy(
                    collection = filteredItems,
                    collectionName = collection.name ?: collectionName
                )
            }
        }
    }

    private fun cachedMdbListRatings(meta: Meta): CachedMdbListRatings? {
        val settings = mdbListSettingsAtLoad ?: return null
        val result = mdbListRepository.cachedRatingsForMeta(
            meta = meta,
            fallbackItemId = itemId,
            fallbackItemType = itemType,
            settings = settings
        ) ?: return null
        return CachedMdbListRatings(result.ratings, settings.enabledRatingOrder())
    }

    private class CachedMdbListRatings(val ratings: MDBListRatings, val order: List<String>)

    private suspend fun loadMDBListRatings(meta: Meta) {
        val settings = mdbListSettingsDataStore.settings.first()
        val isMdbListActive = mdbListRepository.isAvailable(settings)
        val ratingsResult = runCatching {
            mdbListRepository.getRatingsForMeta(
                meta = meta,
                fallbackItemId = itemId,
                fallbackItemType = itemType
            )
        }.getOrNull()

        _uiState.update { state ->
            state.copy(
                mdbListRatings = ratingsResult?.ratings,
                mdbListRatingOrder = settings.enabledRatingOrder()
            ).withRatingSettings(isMdbListActive, settings)
        }
    }

    private suspend fun loadParentalGuide(meta: Meta) {
        val imdbId = meta.id.split(":").firstOrNull()?.takeIf { it.startsWith("tt") }
            ?: meta.imdbId?.takeIf { it.startsWith("tt") }
        if (imdbId != null && imdbId == parentalGuideImdbId) return
        parentalGuideJob?.cancel()
        parentalGuideImdbId = imdbId
        val enabled = imdbId != null && playerSettingsDataStore.playerSettings.first().parentalGuideEnabled
        _uiState.update { it.copy(parentalGuide = emptyList(), parentalGuidePending = enabled) }
        if (!enabled) return
        parentalGuideJob = viewModelScope.launch {
            val entries = parentalGuideRepository.getParentalGuide(imdbId!!)?.rankedEntries().orEmpty()
            _uiState.update { it.copy(parentalGuide = entries, parentalGuidePending = false) }
        }
    }

    private fun loadEpisodeRatingsAsync(meta: Meta) {
        episodeRatingsJob?.cancel()

        val isSeries = meta.type == ContentType.SERIES || meta.type == ContentType.TV || isSeriesLikeType(meta.apiType)
        if (!isSeries) {
            _uiState.update {
                it.copy(
                    episodeImdbRatings = emptyMap(),
                    isEpisodeRatingsLoading = false,
                    episodeRatingsError = null
                )
            }
            return
        }

        episodeRatingsJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    episodeImdbRatings = emptyMap(),
                    isEpisodeRatingsLoading = true,
                    episodeRatingsError = null
                )
            }

            // Ratings the addon supplied on meta.videos[].rating. The repository below
            // still wins wherever it has an entry.
            val addonRatings: Map<Pair<Int, Int>, Double> = meta.videos.mapNotNull { video ->
                val season = video.season ?: return@mapNotNull null
                val episode = video.episode ?: return@mapNotNull null
                val rating = video.rating ?: return@mapNotNull null
                (season to episode) to rating
            }.toMap()

            try {
                val tmdbContentType = resolveTmdbContentType(meta)
                if (tmdbContentType !in listOf(ContentType.SERIES, ContentType.TV)) {
                    _uiState.update {
                        it.copy(
                            episodeImdbRatings = addonRatings,
                            isEpisodeRatingsLoading = false,
                            episodeRatingsError = null
                        )
                    }
                    return@launch
                }

                val tmdbLookupType = tmdbContentType.toApiString()
                val tmdbIdString = tmdbService.ensureTmdbId(meta.id, tmdbLookupType, fallbackImdbId = meta.imdbId)
                    ?: tmdbService.ensureTmdbId(itemId, itemType, fallbackImdbId = meta.imdbId)
                val tmdbId = tmdbIdString?.toIntOrNull()
                val imdbId = extractImdbId(meta.id) ?: extractImdbId(itemId) ?: meta.imdbId

                if (tmdbId == null && imdbId == null) {
                    _uiState.update { state ->
                        if (state.meta == null || state.meta.id != meta.id) {
                            state
                        } else {
                            state.copy(
                                episodeImdbRatings = addonRatings,
                                isEpisodeRatingsLoading = false,
                                episodeRatingsError = if (addonRatings.isEmpty()) {
                                    localizedContext.getString(R.string.ratings_unavailable)
                                } else {
                                    null
                                }
                            )
                        }
                    }
                    return@launch
                }

                val ratings = imdbEpisodeRatingsRepository.getEpisodeRatings(
                    imdbId = imdbId,
                    tmdbId = tmdbId,
                    addonEpisodes = meta.videos.map { AddonEpisodeAirDate(it.season, it.episode, it.released) }
                )

                _uiState.update { state ->
                    if (state.meta == null || state.meta.id != meta.id) {
                        state
                    } else {
                        state.copy(
                            episodeImdbRatings = addonRatings + ratings,
                            isEpisodeRatingsLoading = false,
                            episodeRatingsError = null
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Failed to load episode ratings for ${meta.id}: ${error.message}")
                _uiState.update { state ->
                    if (state.meta == null || state.meta.id != meta.id) {
                        state
                    } else {
                        state.copy(
                            episodeImdbRatings = addonRatings,
                            isEpisodeRatingsLoading = false,
                            episodeRatingsError = if (addonRatings.isEmpty()) {
                                localizedContext.getString(R.string.ratings_load_error)
                            } else {
                                null
                            }
                        )
                    }
                }
            }
        }
    }

    private suspend fun enrichMeta(meta: Meta): Meta {
        val settings = tmdbSettingsDataStore.settings.first()
        if (!settings.enabled) return meta

        val tmdbContentType = resolveTmdbContentType(meta)
        val tmdbLookupType = tmdbContentType.toApiString()
        val tmdbId = tmdbService.ensureTmdbId(meta.id, tmdbLookupType, fallbackImdbId = meta.imdbId)
            ?: tmdbService.ensureTmdbId(itemId, itemType, fallbackImdbId = meta.imdbId)
            ?: return meta

        val isSeries = isSeriesLikeType(meta.apiType)
        val needsEpisodes = settings.useEpisodes && isSeries

        // Fetch the main TMDB enrichment on the render path; episode enrichment
        // is deferred to the background (see below).
        val tmdbT0 = android.os.SystemClock.elapsedRealtime()
        val enrichment = withContext(Dispatchers.IO) {
            tmdbMetadataService.fetchEnrichment(
                tmdbId = tmdbId,
                contentType = tmdbContentType,
                language = settings.language,
                onHeroReady = { hero ->
                    withContext(Dispatchers.Main.immediate) {
                        _uiState.update { state ->
                            val current = state.meta ?: meta
                            state.copy(
                                meta = current.copy(
                                    background = if (settings.useArtwork) hero.backdrop ?: current.background else current.background,
                                    logo = if (settings.useArtwork) hero.logo ?: current.logo else current.logo,
                                    description = if (settings.useBasicInfo) hero.description ?: current.description else current.description,
                                    genres = if (settings.useBasicInfo && hero.genres.isNotEmpty()) hero.genres else current.genres,
                                    runtime = if (settings.useDetails) hero.runtimeMinutes?.toString() ?: current.runtime else current.runtime
                                ),
                                tmdbRating = if (settings.useBasicInfo) hero.rating?.toFloat() ?: state.tmdbRating else state.tmdbRating,
                                heroTextHeld = false
                            )
                        }
                        // The initial hero has already been presented. Do not block credits
                        // behind another image-presentation wait when enriched artwork arrives.
                    }
                }
            )
        }
        // Only the main enrichment (synopsis/cast/backdrop/logo/genres/...)
        // gates the render. Episode enrichment - the slow, series-only part,
        // up to ~7 s - is fetched in the background and merged into the
        // already-published meta, so the details text does not wait on it.
        // The merge changes only per-episode fields on the SAME video list,
        // and nextToWatch does not depend on it, so the hero button and focus
        // are unaffected.
        android.util.Log.i(
            "MetaTiming",
            "META_TMDB main_ms=${android.os.SystemClock.elapsedRealtime() - tmdbT0} " +
                "episodes=$needsEpisodes"
        )
        if (needsEpisodes) {
            launchEpisodeEnrichmentMerge(tmdbId, settings, meta.videos)
        }

        // Store TMDB rating separately so it can be shown with its own icon on the details screen.
        if (enrichment?.rating != null && settings.useBasicInfo) {
            _uiState.update { it.copy(tmdbRating = enrichment.rating.toFloat()) }
        }

        if (enrichment?.collectionId != null) {
            loadCollectionAsync(enrichment.collectionId, enrichment.collectionName, settings)
        }

        return if (enrichment == null) meta else mergeEnrichment(meta, enrichment, settings, isSeries)
    }

    /**
     * Episode enrichment (TMDB per-episode titles/overviews/air-dates/
     * stills/runtimes) is the slow, series-only part of TMDB enrichment - up to
     * ~7 s, against under 2 s for the main enrichment. It does not change the
     * episode SET, and neither the synopsis, cast, nor nextToWatch depend on it,
     * so it is fetched off the initial render path and merged into the
     * already-published meta when it lands. Details text and the hero button
     * render at main-enrichment speed; per-episode titles and stills fill in shortly after.
     */
    private fun launchEpisodeEnrichmentMerge(
        tmdbId: String,
        settings: TmdbSettings,
        baseVideos: List<Video>
    ) {
        viewModelScope.launch {
            val t0 = android.os.SystemClock.elapsedRealtime()
            val episodeMap = try {
                withContext(Dispatchers.IO) {
                    tmdbMetadataService.fetchEpisodeEnrichment(
                        tmdbId = tmdbId,
                        seasonNumbers = baseVideos.mapNotNull { it.season }.distinct(),
                        language = settings.language
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyMap()
            }
            android.util.Log.i(
                "MetaTiming",
                "META_EPISODES ms=${android.os.SystemClock.elapsedRealtime() - t0} count=${episodeMap.size}"
            )
            if (episodeMap.isEmpty()) return@launch
            _uiState.update { state ->
                // applyMeta publishes meta microseconds after enrichMeta returns,
                // seconds before this fetch completes, so meta is set here. If it
                // somehow is not, skip rather than resurrect a stale meta.
                val current = state.meta ?: return@update state
                val enrichedMeta = current.copy(videos = enrichVideosWithEpisodes(current.videos, episodeMap, settings))
                state.copy(
                    meta = enrichedMeta,
                    episodesForSeason = getEpisodesForSeason(enrichedMeta, state.selectedSeason)
                )
            }
        }
    }

    private fun enrichVideosWithEpisodes(
        videos: List<Video>,
        episodeMap: Map<Pair<Int, Int>, com.nuvio.tv.core.tmdb.TmdbEpisodeEnrichment>,
        settings: TmdbSettings
    ): List<Video> = videos.map { video ->
        val key = if (video.season != null && video.episode != null) video.season to video.episode else null
        val ep = key?.let { episodeMap[it] }
        video.copy(
            title = if (settings.useEpisodes) ep?.title ?: video.title else video.title,
            overview = if (settings.useEpisodes) ep?.overview ?: video.overview else video.overview,
            released = selectEpisodeReleaseValue(
                addonReleased = video.released,
                tmdbAirDate = ep?.airDate,
                useTmdbReleaseDates = false
            ),
            thumbnail = if (settings.useEpisodes) ep?.thumbnail ?: video.thumbnail else video.thumbnail,
            runtime = if (settings.useEpisodes) ep?.runtimeMinutes ?: video.runtime else video.runtime,
            seasonPoster = if (settings.useSeasonPosters) ep?.seasonPoster ?: video.seasonPoster else video.seasonPoster
        )
    }

    private fun resolveTmdbContentType(meta: Meta): ContentType {
        val fromRoute = parseApiTypeToContentType(itemType)
        if (fromRoute != null) return fromRoute

        val fromMetaApi = parseApiTypeToContentType(meta.apiType)
        if (fromMetaApi != null) return fromMetaApi

        return when (meta.type) {
            ContentType.SERIES, ContentType.TV -> ContentType.SERIES
            ContentType.MOVIE -> ContentType.MOVIE
            else -> ContentType.MOVIE
        }
    }

    private fun parseApiTypeToContentType(apiType: String?): ContentType? {
        val normalized = apiType?.trim()?.lowercase().orEmpty()
        return when (normalized) {
            "movie", "film" -> ContentType.MOVIE
            "series", "tv", "show", "tvshow", "anime" -> ContentType.SERIES
            else -> null
        }
    }

    internal fun selectEntryEpisodeSeason(season: Int) {
        selectSeason(season, SeasonSelectionMode.ENTRY_EPISODE)
    }

    private fun selectSeason(season: Int, mode: SeasonSelectionMode = SeasonSelectionMode.MANUAL) {
        val meta = _uiState.value.meta ?: return
        seasonSelectionMode = mode
        val episodes = getEpisodesForSeason(meta, season)
        _uiState.update {
            it.copy(
                selectedSeason = season,
                episodesForSeason = episodes
            )
        }
    }

    private fun getEpisodesForSeason(meta: Meta, season: Int): List<Video> {
        val videos = meta.videos
        if (meta.apiType.equals("tv", ignoreCase = true)) {
            // Match Mobile's groupedEpisodesForDisplay: ignore unnumbered EPG
            // rows and group videos without a season under specials (season 0).
            return videos
                .filter { it.season != null || it.episode != null }
                .filter { (it.season ?: 0) == season }
                .map { if (it.season == null) it.copy(season = 0) else it }
                .sortedBy { it.episode }
        }
        val filtered = videos.filter { it.season == season }
        if (filtered.isNotEmpty()) return filtered.sortedBy { it.episode }
        // Fallback: if no videos match the season (e.g. "other" type with
        // null seasons), return all videos with synthetic season/episode
        // numbers so the episode UI can track watched state.
        if (videos.isNotEmpty() && videos.all { it.season == null }) {
            return videos.mapIndexed { index, video ->
                video.copy(season = 1, episode = index + 1)
            }
        }
        return emptyList()
    }

    private fun selectCommentsMode(mode: CommentsMode) {
        val meta = _uiState.value.meta ?: return
        if (_uiState.value.commentsMode == mode) return
        val nextTarget = resolveCommentsEpisodeTarget(
            meta = meta,
            preferredSeason = _uiState.value.selectedSeason,
            existingTarget = _uiState.value.commentsEpisodeTarget
        )
        _uiState.update {
            it.copy(
                commentsMode = mode,
                commentsEpisodeTarget = nextTarget,
                selectedComment = null
            )
        }
        if (traktCommentsEnabled && traktAuthenticated && supportsComments(meta)) {
            loadComments(meta, forceRefresh = true)
        }
    }

    private fun selectCommentsEpisode(video: Video) {
        val meta = _uiState.value.meta ?: return
        if (_uiState.value.commentsEpisodeTarget?.id == video.id && _uiState.value.commentsMode == CommentsMode.EPISODE) {
            return
        }
        _uiState.update {
            it.copy(
                commentsMode = CommentsMode.EPISODE,
                commentsEpisodeTarget = video,
                selectedComment = null
            )
        }
        if (traktCommentsEnabled && traktAuthenticated && supportsComments(meta)) {
            loadComments(meta, forceRefresh = true)
        }
    }

    private fun currentCommentsEpisodeTarget(meta: Meta): Video? {
        val state = _uiState.value
        if (state.commentsMode != CommentsMode.EPISODE) return null
        return resolveCommentsEpisodeTarget(
            meta = meta,
            preferredSeason = state.selectedSeason,
            existingTarget = state.commentsEpisodeTarget
        )
    }

    private fun resolveCommentsEpisodeTarget(
        meta: Meta,
        preferredSeason: Int,
        existingTarget: Video?
    ): Video? {
        val allEpisodes = meta.videos.filter { it.season != null && it.episode != null }
        if (allEpisodes.isEmpty()) return null

        existingTarget
            ?.takeIf { target ->
                allEpisodes.any { episode ->
                    episode.season == target.season && episode.episode == target.episode
                }
            }
            ?.let { return it }

        val nextToWatch = _uiState.value.nextToWatch
        nextToWatch?.nextVideoId
            ?.let { nextVideoId ->
                allEpisodes.firstOrNull { episode -> episode.id == nextVideoId }
            }
            ?.let { return it }

        nextToWatch
            ?.takeIf { it.nextSeason != null && it.nextEpisode != null }
            ?.let { target ->
                allEpisodes.firstOrNull { episode ->
                    episode.season == target.nextSeason && episode.episode == target.nextEpisode
                }
            }
            ?.let { return it }

        return allEpisodes.firstOrNull { it.season == preferredSeason }
            ?: allEpisodes.firstOrNull { (it.season ?: 0) > 0 }
            ?: allEpisodes.first()
    }

    private fun reevaluateSeriesWatchedBadge() {
        val contentId = _effectiveContentId.value
        val meta = _uiState.value.meta ?: return
        if (!isSeriesLikeType(meta.apiType)) return
        watchedBadgeJob?.cancel()
        watchedBadgeJob = viewModelScope.launch {
            // Release dates are parsed once per episode list, off the main thread.
            withContext(Dispatchers.Default) { watchableEpisodesLookup.watchableEpisodes(meta.videos) }
            if (_effectiveContentId.value != contentId) return@launch
            val badge = currentSeriesWatchedBadge() ?: return@launch
            // The saved badge ids change once the profile is resolved and its ids are loaded, from the
            // episodes as they are then; a newer call replaces this one.
            seriesBadgeSync.sync(badge, ::currentSeriesWatchedBadge)
            _uiState.update { state ->
                if (state.isMovieWatched == badge.allWatched) state else state.copy(isMovieWatched = badge.allWatched)
            }
        }
    }

    /** The series' badge from the episodes Details shows now, or null when it is not a series with episodes. */
    private fun currentSeriesWatchedBadge(): SeriesWatchedBadge? {
        val contentId = _effectiveContentId.value
        val meta = _uiState.value.meta ?: return null
        if (!isSeriesLikeType(meta.apiType)) return null
        val allWatched = seriesFullyWatched(
            episodes = watchableEpisodesLookup.watchableEpisodes(meta.videos),
            watchedEpisodes = _uiState.value.watchedEpisodes,
            progressMap = _uiState.value.episodeProgressMap
        ) ?: return null
        val allIds = buildSet {
            add(contentId)
            meta.id.takeIf { it.isNotBlank() && it != contentId }?.let { add(it) }
            itemId.takeIf { it.isNotBlank() && it != contentId }?.let { add(it) }
        }
        // Both inputs must come from one profile; until both have been read, the badge belongs to none.
        val episodesProfileId = watchedEpisodesProfileId?.takeIf { it == episodeProgressProfileId }
        return SeriesWatchedBadge(allIds, allWatched, episodesProfileId)
    }

    private fun calculateNextToWatch(source: String = "observer") {
        refreshRewatchEpisodes()
        val meta = _uiState.value.meta ?: return
        val progressMap = _uiState.value.episodeProgressMap
        val watchedEpisodes = _uiState.value.watchedEpisodes
        val isSeries = isSeriesLikeType(meta.apiType)
        // Movie resume always follows its own progress; for series, a recompute from empty progress
        // must not clobber a good nextToWatch that the applyMetaWithEnrichment refine already set.
        val fromData = !isSeries || hasNextToWatchData(progressMap, watchedEpisodes, serverStates.size)
        if (!fromData && _uiState.value.nextToWatch != null) {
            return
        }
        nextToWatchJob?.cancel()

        nextToWatchJob = viewModelScope.launch {
            val nextToWatch = computeNextToWatch(meta, progressMap, watchedEpisodes)
            updateNextToWatch(nextToWatch, source, fromData)
        }
    }

    private suspend fun nextToWatchSnapshotInputs(): Pair<Map<Pair<Int, Int>, WatchProgress>, Set<Pair<Int, Int>>> {
        val cid = _effectiveContentId.value
        val state = _uiState.value
        return pickNextToWatchInputs(
            observedProgress = state.episodeProgressMap,
            observedWatched = state.watchedEpisodes,
            readProgress = { watchProgressRepository.getAllEpisodeProgress(cid).first() },
            readWatched = { watchedItemsPreferences.getWatchedEpisodesForContent(cid).first() }
        )
    }

    private suspend fun refreshNextToWatchFromSnapshot(meta: Meta, source: String) {
        val (progressMap, watchedEpisodes) = nextToWatchSnapshotInputs()
        updateNextToWatch(
            computeNextToWatch(meta, progressMap, watchedEpisodes),
            source,
            hasNextToWatchData(progressMap, watchedEpisodes, serverStates.size)
        )
    }

    private fun onWatchedEpisodesChangedForServer() {
        val now = System.currentTimeMillis()
        _optimisticUnmarks.forEach { serverUnmarks.putIfAbsent(it, now) }
        _optimisticMarks.forEach { serverUnmarks.remove(it) }
        if (serverStates.isEmpty()) return
        _uiState.value.meta?.let { loadServerEpisodeStates(it, reload = true) }
    }

    private fun loadServerEpisodeStates(meta: Meta, reload: Boolean = false) {
        if (meta.apiType !in listOf("series", "tv") || (!reload && serverStates.isNotEmpty())) return
        serverStatesJob?.cancel()
        serverStatesJob = viewModelScope.launch {
            val contentId = _effectiveContentId.value
            val states = withTimeoutOrNull(SERVER_STATES_TIMEOUT_MS) {
                serverEpisodeStates.load(meta.apiType, if (isServerItem) itemId else contentId)
            }.orEmpty()
            if (states.isEmpty()) return@launch
            serverStates = states
            calculateNextToWatch("server_states")
        }
    }

    /**
     * The last completed canonical mark, by time, or null when there is none.
     *
     * A mark inside the run and a mark past it both carry the time of the viewing, so the newest mark
     * is what tells the run where the user is now. The local watched items cover batch marks that
     * have not reached the progress map yet, and the progress map covers playback marks.
     */
    private suspend fun latestCompletedCanonicalMark(
        progressMap: Map<Pair<Int, Int>, WatchProgress>,
    ): Triple<Int, Int, Long>? {
        val marks = buildMap<Pair<Int, Int>, Long> {
            watchedItemsPreferences.getWatchedEpisodesWithTimestamps(_effectiveContentId.value)
                .first()
                .forEach { (position, watchedAt) -> put(position, watchedAt) }
            progressMap.values.forEach { progress ->
                val season = progress.season ?: return@forEach
                val episode = progress.episode ?: return@forEach
                if (!progress.isCompleted()) return@forEach
                val position = season to episode
                put(position, maxOf(get(position) ?: 0L, progress.lastWatched))
            }
        }
        val latest = marks.maxByOrNull { (_, watchedAt) -> watchedAt } ?: return null
        return Triple(latest.key.first, latest.key.second, latest.value)
    }

    private suspend fun computeNextToWatch(
        meta: Meta,
        localProgressMap: Map<Pair<Int, Int>, WatchProgress> = emptyMap(),
        localWatchedEpisodes: Set<Pair<Int, Int>> = emptySet()
    ): NextToWatch {
        val isSeries = isSeriesLikeType(meta.apiType)

        if (!isSeries) {
            val progress = watchProgressRepository.getProgress(_effectiveContentId.value)
                .flowOn(Dispatchers.Default)
                .first()
            return if (progress != null && shouldResumeProgress(progress)) {
                NextToWatch(
                    watchProgress = progress,
                    isResume = true,
                    nextVideoId = meta.id,
                    nextSeason = null,
                    nextEpisode = null,
                    displayText = localizedContext.getString(R.string.detail_btn_resume)
                )
            } else {
                NextToWatch(
                    watchProgress = null,
                    isResume = false,
                    nextVideoId = meta.id,
                    nextSeason = null,
                    nextEpisode = null,
                    displayText = localizedContext.getString(R.string.detail_btn_play)
                )
            }
        }

        val allEpisodes = meta.videos
            .filter { it.season != null && it.episode != null }
            .filter { !it.isFlaggedUnavailable() }
            .sortedWith(compareBy({ it.season }, { it.episode }))

        if (allEpisodes.isEmpty()) {
            return NextToWatch(
                watchProgress = null,
                isResume = false,
                nextVideoId = meta.id,
                nextSeason = null,
                nextEpisode = null,
                displayText = localizedContext.getString(R.string.detail_btn_play)
            )
        }

        val nonSpecialEpisodes = allEpisodes.filter { (it.season ?: 0) > 0 }
        val episodePool = if (nonSpecialEpisodes.isNotEmpty()) nonSpecialEpisodes else allEpisodes
        val (progressMap, watchedEpisodes) = com.nuvio.tv.data.mediaserver.mergeServerEpisodeStates(
            serverStates.withoutUnmarked(serverUnmarks.toMap()), localProgressMap, localWatchedEpisodes,
            _effectiveContentId.value, episodePool
        )

        // A rewatch run the user is following decides where Play goes while the canonical watch has
        // not moved past the run's next step. A local mark of that step is part of the run and moves
        // it forward, while an episode the user watched further after the run retires it. When the
        // run has no episode after it, or the account holds no run for this series, the canonical
        // position decides exactly as it does without a run.
        val rewatchRun = rewatchRunFor(meta.id) ?: rewatchRunFor(_effectiveContentId.value)
        if (rewatchRun != null) {
            val showUnairedNextUp = layoutPreferenceDataStore.showUnairedNextUp.first()
            val expectedNext = nextEpisodeAfterRun(
                episodes = episodePool,
                run = rewatchRun,
                showUnairedNextUp = showUnairedNextUp,
            )
            val latestMark = latestCompletedCanonicalMark(progressMap)
            val action = rewatchRun.playActionFor(
                expectedNextSeason = expectedNext?.season,
                expectedNextEpisode = expectedNext?.episode,
                latestMarkSeason = latestMark?.first,
                latestMarkEpisode = latestMark?.second,
                latestMarkedAtEpochMs = latestMark?.third ?: 0L,
            )
            val runEpisode = when (action) {
                RewatchPlayAction.KEEP -> expectedNext
                RewatchPlayAction.ADVANCE -> expectedNext?.let { next ->
                    val advancedRun = rewatchRun.copy(
                        seasonNumber = next.season ?: rewatchRun.seasonNumber,
                        episodeNumber = next.episode ?: rewatchRun.episodeNumber,
                        markedAtEpochMs = latestMark?.third ?: rewatchRun.markedAtEpochMs,
                    )
                    nextEpisodeAfterRun(episodePool, advancedRun, showUnairedNextUp)
                }
                RewatchPlayAction.REJECT -> null
            }
            if (runEpisode != null) {
                // Starting the run's next episode does not throw away the position the user already
                // reached in it: the player resumes from there, and the button says so.
                val runProgress = runEpisode.season?.let { season ->
                    runEpisode.episode?.let { episode -> progressMap[season to episode] }
                }?.takeIf { progress -> shouldResumeProgress(progress) }
                return NextToWatch(
                    watchProgress = runProgress,
                    isResume = runProgress != null,
                    nextVideoId = runEpisode.id,
                    nextSeason = runEpisode.season,
                    nextEpisode = runEpisode.episode,
                    displayText = if (runProgress != null) {
                        localizedContext.getString(
                            R.string.detail_btn_resume_episode,
                            runEpisode.season,
                            runEpisode.episode
                        )
                    } else {
                        localizedContext.getString(
                            R.string.detail_btn_next_episode,
                            runEpisode.season,
                            runEpisode.episode
                        )
                    }
                )
            }
        }

        val useFurthestEpisode = layoutPreferenceDataStore.nextUpFromFurthestEpisode.first()
        val latestSeriesProgress = if (useFurthestEpisode) {
            // When using furthest episode mode, consider both progressMap entries
            // AND watchedEpisodes (batch marks) to find the furthest watched episode.
            val furthestFromProgress = progressMap.values
                .filter { it.isCompleted() || shouldResumeProgress(it) }
                .maxWithOrNull(
                    compareBy<WatchProgress> { it.season ?: 0 }
                        .thenBy { it.episode ?: 0 }
                )
            val furthestFromWatched = watchedEpisodes
                .maxWithOrNull(compareBy<Pair<Int, Int>> { it.first }.thenBy { it.second })
                ?.let { (s, e) ->
                    // Only use watchedEpisodes entry if it's further than progressMap
                    val progressFurthest = furthestFromProgress?.let { (it.season ?: 0) to (it.episode ?: 0) }
                    if (progressFurthest == null || s > progressFurthest.first || (s == progressFurthest.first && e > progressFurthest.second)) {
                        episodePool.firstOrNull { it.season == s && it.episode == e }?.let { video ->
                            WatchProgress(
                                contentId = _effectiveContentId.value,
                                contentType = "series",
                                name = "",
                                poster = null, backdrop = null, logo = null,
                                videoId = video.id,
                                season = video.season,
                                episode = video.episode,
                                episodeTitle = video.title,
                                position = 1L, duration = 1L,
                                lastWatched = System.currentTimeMillis(),
                                progressPercent = 100f
                            )
                        }
                    } else null
                }
            furthestFromWatched ?: furthestFromProgress
        } else {
            progressMap.values
                .sortedWith(
                    compareByDescending<WatchProgress> { it.lastWatched }
                        .thenByDescending { it.season ?: 0 }
                        .thenByDescending { it.episode ?: 0 }
                )
                .firstOrNull()
        }
        val effectiveLatestProgress = latestSeriesProgress ?: run {
            if (watchedEpisodes.isEmpty()) null
            else {
                val watchedWithTimestamps = watchedItemsPreferences
                    .getWatchedEpisodesWithTimestamps(_effectiveContentId.value)
                    .first()
                val highest = watchedWithTimestamps.entries
                    .maxWithOrNull(compareBy<Map.Entry<Pair<Int, Int>, Long>> { it.value }
                        .thenBy { it.key.first }
                        .thenBy { it.key.second })
                highest?.let { (key, watchedAt) ->
                    val (s, e) = key
                    episodePool.firstOrNull { it.season == s && it.episode == e }?.let { video ->
                        WatchProgress(
                            contentId = _effectiveContentId.value,
                            contentType = "series",
                            name = "",
                            poster = null, backdrop = null, logo = null,
                            videoId = video.id,
                            season = video.season,
                            episode = video.episode,
                            episodeTitle = video.title,
                            position = 1L, duration = 1L,
                            lastWatched = watchedAt,
                            progressPercent = 100f
                        )
                    }
                }
            }
        }
        val defaultEpisode = findPreferredDefaultEpisode(meta)?.takeIf { preferred ->
            episodePool.any { it.id == preferred.id }
        }

        return buildNextToWatchFromLatestProgress(
            latestProgress = effectiveLatestProgress,
            episodes = episodePool,
            fallbackProgressMap = progressMap,
            watchedEpisodes = watchedEpisodes,
            metaId = meta.id,
            defaultEpisode = defaultEpisode,
            isRewatchMode = !useFurthestEpisode
        )
    }

    private fun buildNextToWatchFromLatestProgress(
        latestProgress: WatchProgress?,
        episodes: List<Video>,
        fallbackProgressMap: Map<Pair<Int, Int>, WatchProgress>,
        watchedEpisodes: Set<Pair<Int, Int>> = emptySet(),
        metaId: String,
        defaultEpisode: Video? = null,
        isRewatchMode: Boolean = false
    ): NextToWatch {
        if (episodes.isEmpty()) {
            return NextToWatch(
                watchProgress = null,
                isResume = false,
                nextVideoId = metaId,
                nextSeason = null,
                nextEpisode = null,
                displayText = localizedContext.getString(R.string.detail_btn_play)
            )
        }

        val anchoredProgress = resolveNextToWatchLatestProgress(
            latestProgress = latestProgress,
            progressEntries = fallbackProgressMap.values,
            isResumable = ::shouldResumeProgress,
            nextUpFromFurthestEpisode = !isRewatchMode
        )

        if (anchoredProgress?.season != null && anchoredProgress.episode != null) {
            val season = anchoredProgress.season
            val episode = anchoredProgress.episode
            val matchedIndex = episodes.indexOfFirst { it.season == season && it.episode == episode }

            if (shouldResumeProgress(anchoredProgress)) {
                val matchedEpisode = if (matchedIndex >= 0) episodes[matchedIndex] else null
                return NextToWatch(
                    watchProgress = anchoredProgress,
                    isResume = true,
                    nextVideoId = matchedEpisode?.id ?: anchoredProgress.videoId,
                    nextSeason = season,
                    nextEpisode = episode,
                    displayText = localizedContext.getString(R.string.detail_btn_resume_episode, season, episode)
                )
            }

            if (anchoredProgress.isCompleted() && matchedIndex >= 0) {
                if (isRewatchMode) {
                    // In rewatch mode, simply take the next episode regardless of watched state
                    val next = episodes.getOrNull(matchedIndex + 1)
                    if (next != null) {
                        return NextToWatch(
                            watchProgress = null,
                            isResume = false,
                            nextVideoId = next.id,
                            nextSeason = next.season,
                            nextEpisode = next.episode,
                            displayText = localizedContext.getString(R.string.detail_btn_next_episode, next.season, next.episode)
                        )
                    }
                } else {
                    // Normal mode: skip already watched episodes
                    val nextUnwatched = episodes.subList(matchedIndex + 1, episodes.size)
                        .firstOrNull { candidate ->
                            val s = candidate.season ?: return@firstOrNull true
                            val e = candidate.episode ?: return@firstOrNull true
                            val progress = fallbackProgressMap[s to e]
                            val isWatched = progress?.isCompleted() == true || (s to e) in watchedEpisodes
                            !isWatched
                        }
                    if (nextUnwatched != null) {
                        return NextToWatch(
                            watchProgress = null,
                            isResume = false,
                            nextVideoId = nextUnwatched.id,
                            nextSeason = nextUnwatched.season,
                            nextEpisode = nextUnwatched.episode,
                            displayText = localizedContext.getString(R.string.detail_btn_next_episode, nextUnwatched.season, nextUnwatched.episode)
                        )
                    }
                }
            }
        }

        val resumable = resumableEntries(
            entries = fallbackProgressMap.values,
            isResumable = ::shouldResumeProgress,
            nextUpFromFurthestEpisode = !isRewatchMode
        )
        var resumeEpisode: Video? = null
        var resumeProgress: WatchProgress? = null
        var nextUnwatchedEpisode: Video? = null

        for (episode in episodes) {
            val season = episode.season ?: continue
            val ep = episode.episode ?: continue
            val progress = fallbackProgressMap[season to ep]

            if (progress != null) {
                if (progress in resumable) {
                    resumeEpisode = episode
                    resumeProgress = progress
                    break
                } else if (progress.isCompleted()) {
                    continue
                }
            }
            // Check watchedEpisodes — covers both batch marks and episodes
            // that haven't propagated to episodeProgressMap yet.
            if (progress == null && (season to ep) in watchedEpisodes) {
                continue
            }
            if (progress == null) {
                if (nextUnwatchedEpisode == null) {
                    nextUnwatchedEpisode = episode
                }
                if (resumeEpisode == null) {
                    break
                }
            }
        }

        return when {
            resumeEpisode != null && resumeProgress != null -> {
                NextToWatch(
                    watchProgress = resumeProgress,
                    isResume = true,
                    nextVideoId = resumeEpisode.id,
                    nextSeason = resumeEpisode.season,
                    nextEpisode = resumeEpisode.episode,
                    displayText = localizedContext.getString(R.string.detail_btn_resume_episode, resumeEpisode.season, resumeEpisode.episode)
                )
            }
            nextUnwatchedEpisode != null -> {
                val hasWatchedSomething = fallbackProgressMap.isNotEmpty()
                val preferredEpisode = if (hasWatchedSomething) nextUnwatchedEpisode else (defaultEpisode ?: nextUnwatchedEpisode)
                val s = preferredEpisode.season
                val e = preferredEpisode.episode
                NextToWatch(
                    watchProgress = null,
                    isResume = false,
                    nextVideoId = preferredEpisode.id,
                    nextSeason = s,
                    nextEpisode = e,
                    displayText = if (hasWatchedSomething) {
                        localizedContext.getString(R.string.detail_btn_next_episode, s, e)
                    } else {
                        localizedContext.getString(R.string.detail_btn_play_episode, s, e)
                    }
                )
            }
            else -> {
                // Fork: this branch is reached only when every
                // available episode is watched and none is resumable - e.g.
                // the newest aired episode of an ongoing series was just
                // finished and the next is unreleased. Target the LAST episode
                // (an honest replay, not S1E1) and flag
                // the state so the hero source line suppresses itself.
                val lastEpisode = episodes.lastOrNull()
                NextToWatch(
                    watchProgress = null,
                    isResume = false,
                    nextVideoId = lastEpisode?.id ?: metaId,
                    nextSeason = lastEpisode?.season,
                    nextEpisode = lastEpisode?.episode,
                    displayText = if (lastEpisode != null) {
                        localizedContext.getString(R.string.detail_btn_play_episode, lastEpisode.season, lastEpisode.episode)
                    } else {
                        localizedContext.getString(R.string.detail_btn_play)
                    },
                    isCaughtUp = true
                )
            }
        }
    }

    private fun findPreferredDefaultEpisode(meta: Meta): Video? {
        val defaultVideoId = meta.behaviorHints?.defaultVideoId ?: return null
        return meta.videos.firstOrNull { it.id == defaultVideoId && !it.isFlaggedUnavailable() }
    }

    // Same rule the player uses to resume, so Resume never restarts from 0
    private fun shouldResumeProgress(progress: WatchProgress): Boolean = progress.isInProgress()

    private fun toggleLibrary() {
        if (
            _uiState.value.defaultLibraryTogglePending ||
            _uiState.value.removalConfirmations.isNotEmpty()
        ) {
            return
        }
        val meta = _uiState.value.meta ?: return
        viewModelScope.launch {
            val input = meta.toLibraryEntryInput()
            val wasInWatchlist = _uiState.value.isInWatchlist
            val wasInLibrary = _uiState.value.isInLibrary
            _uiState.update { it.copy(defaultLibraryTogglePending = true) }
            runCatching {
                withLibraryToggleTimeout({ context.getString(com.nuvio.tv.R.string.detail_error_update_library_failed) }) {
                    libraryRepository.toggleDefaultMerging(input, navigationAlias())
                }
            }.onSuccess { result ->
                if (result.requiresRemovalConfirmation) {
                    pendingDefaultLibraryToggle = input
                    _uiState.update {
                        it.copy(
                            defaultLibraryTogglePending = false,
                            removalConfirmations = result.requiredRemovalConfirmations
                        )
                    }
                    return@onSuccess
                }
                pendingDefaultLibraryToggle = null
                _uiState.update { it.copy(defaultLibraryTogglePending = false) }
                showMessage(
                    localizedContext.libraryToggleMessage(wasInLibrary || wasInWatchlist, result.addedStatus, result.added)
                )
            }.onFailure { error ->
                pendingDefaultLibraryToggle = null
                _uiState.update { it.copy(defaultLibraryTogglePending = false) }
                showMessage(
                    message = error.message ?: context.getString(com.nuvio.tv.R.string.detail_error_update_library_failed),
                    isError = true
                )
            }
        }
    }

    private fun navigationAlias(): TitleAlias? = TitleAlias.of(itemId, itemType)

    private suspend fun toggleDefaultWithTimeout(
        input: LibraryEntryInput,
        confirmedRemovalProviders: Set<TrackingProviderId> = emptySet()
    ): TrackingMembershipApplyResult =
        withLibraryToggleTimeout({ context.getString(com.nuvio.tv.R.string.detail_error_update_library_failed) }) {
            libraryRepository.toggleDefault(input, confirmedRemovalProviders)
        }

    private fun openListPicker() {
        val state = _uiState.value
        val meta = state.meta ?: return
        if (state.showListPicker || state.pickerPending) return
        loadedPickerMembership = emptyMap()
        _uiState.update {
            it.copy(
                showListPicker = true,
                pickerMembership = mergeTrackingMembershipWithTabs(it.libraryListTabs, emptyMap()),
                pickerPending = true,
                pickerError = null
            )
        }
        listPickerLoadJob = viewModelScope.launch {
            runCatching {
                val snapshot = libraryRepository.getMembershipSnapshot(meta.toLibraryEntryInput())
                _uiState.update {
                    it.copy(
                        pickerMembership = mergeTrackingMembershipWithTabs(it.libraryListTabs, snapshot.listMembership),
                        pickerPending = false,
                        pickerError = null
                    )
                }
                loadedPickerMembership = _uiState.value.pickerMembership
            }.onFailure { error ->
                ensureActive()
                _uiState.update {
                    it.copy(
                        pickerPending = false,
                        pickerError = error.message ?: context.getString(com.nuvio.tv.R.string.detail_error_load_lists_failed),
                        showListPicker = false
                    )
                }
                showMessage(error.message ?: context.getString(com.nuvio.tv.R.string.detail_error_load_lists_failed), isError = true)
            }
        }
    }

    private fun togglePickerMembership(listKey: String) {
        _uiState.update { current ->
            val updatedMembership = toggleTrackingMembershipSelection(
                tabs = current.libraryListTabs,
                membership = current.pickerMembership,
                listKey = listKey,
                contentType = current.meta?.apiType
            ) ?: return@update current
            current.copy(
                pickerMembership = updatedMembership,
                pickerError = null
            )
        }
    }

    private fun changedPickerMembership() = ListMembershipChanges(
        desiredMembership = changedTrackingMembership(loadedPickerMembership, _uiState.value.pickerMembership)
    )

    private fun savePickerMembership() {
        if (_uiState.value.pickerPending) return
        val meta = _uiState.value.meta ?: return

        viewModelScope.launch {
            _uiState.update { it.copy(pickerPending = true, pickerError = null) }
            runCatching {
                libraryRepository.applyMembershipChanges(
                    item = meta.toLibraryEntryInput(),
                    changes = changedPickerMembership()
                )
            }.onSuccess { result ->
                if (result.requiresRemovalConfirmation) {
                    pendingDefaultLibraryToggle = null
                    _uiState.update {
                        it.copy(
                            pickerPending = false,
                            removalConfirmations = result.requiredRemovalConfirmations
                        )
                    }
                } else {
                    completePickerSave()
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        pickerPending = false,
                        pickerError = error.message ?: context.getString(com.nuvio.tv.R.string.detail_error_update_lists_failed)
                    )
                }
                showMessage(error.message ?: context.getString(com.nuvio.tv.R.string.detail_error_update_lists_failed), isError = true)
            }
        }
    }

    private fun dismissListPicker() {
        listPickerLoadJob?.cancel()
        pendingDefaultLibraryToggle = null
        _uiState.update {
            it.copy(
                showListPicker = false,
                pickerPending = false,
                pickerError = null,
                defaultLibraryTogglePending = false,
                removalConfirmations = emptyList()
            )
        }
    }

    private fun confirmPickerRemoval() {
        if (_uiState.value.pickerPending || _uiState.value.defaultLibraryTogglePending) return
        val meta = _uiState.value.meta ?: return
        val confirmations = _uiState.value.removalConfirmations
        if (confirmations.isEmpty()) return
        val defaultToggle = pendingDefaultLibraryToggle
        if (defaultToggle != null) {
            confirmDefaultLibraryRemoval(defaultToggle, confirmations)
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(pickerPending = true) }
            runCatching {
                libraryRepository.applyMembershipChanges(
                    item = meta.toLibraryEntryInput(),
                    changes = changedPickerMembership(),
                    confirmedRemovalProviders = confirmations.mapTo(linkedSetOf(), TrackingMembershipRemovalConfirmation::providerId)
                )
            }.onSuccess { result ->
                if (result.requiresRemovalConfirmation) {
                    _uiState.update {
                        it.copy(
                            pickerPending = false,
                            removalConfirmations = result.requiredRemovalConfirmations
                        )
                    }
                } else {
                    completePickerSave()
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        pickerPending = false,
                        removalConfirmations = emptyList(),
                        pickerError = error.message
                            ?: context.getString(com.nuvio.tv.R.string.detail_error_update_lists_failed)
                    )
                }
            }
        }
    }

    private fun confirmDefaultLibraryRemoval(
        input: LibraryEntryInput,
        confirmations: List<TrackingMembershipRemovalConfirmation>
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(defaultLibraryTogglePending = true) }
            runCatching {
                toggleDefaultWithTimeout(
                    input = input,
                    confirmedRemovalProviders = confirmations.mapTo(
                        linkedSetOf(),
                        TrackingMembershipRemovalConfirmation::providerId
                    )
                )
            }.onSuccess { result ->
                if (result.requiresRemovalConfirmation) {
                    _uiState.update {
                        it.copy(
                            defaultLibraryTogglePending = false,
                            removalConfirmations = result.requiredRemovalConfirmations
                        )
                    }
                } else {
                    pendingDefaultLibraryToggle = null
                    _uiState.update {
                        it.copy(
                            defaultLibraryTogglePending = false,
                            removalConfirmations = emptyList()
                        )
                    }
                    showMessage(
                        localizedContext.getString(
                            if (result.added == true) R.string.detail_added_to_library else R.string.detail_removed_from_library
                        )
                    )
                }
            }.onFailure { error ->
                pendingDefaultLibraryToggle = null
                _uiState.update {
                    it.copy(
                        defaultLibraryTogglePending = false,
                        removalConfirmations = emptyList()
                    )
                }
                showMessage(
                    message = error.message
                        ?: context.getString(com.nuvio.tv.R.string.detail_error_update_library_failed),
                    isError = true
                )
            }
        }
    }

    private fun cancelPickerRemoval() {
        pendingDefaultLibraryToggle = null
        _uiState.update {
            it.copy(
                defaultLibraryTogglePending = false,
                removalConfirmations = emptyList()
            )
        }
    }

    private fun completePickerSave() {
        pendingDefaultLibraryToggle = null
        _uiState.update {
            it.copy(
                pickerPending = false,
                showListPicker = false,
                pickerError = null,
                defaultLibraryTogglePending = false,
                removalConfirmations = emptyList()
            )
        }
        showMessage(localizedContext.getString(R.string.detail_lists_updated))
    }

    private fun toggleMovieWatched() {
        val meta = _uiState.value.meta ?: return
        if (_uiState.value.isMovieWatchedPending) return
        if (meta.isSeriesWithWatchableEpisodes()) {
            toggleSeriesWatched(meta)
            return
        }
        if (!meta.isWatchedAsOneItem()) return

        viewModelScope.launch {
            _uiState.update { it.copy(isMovieWatchedPending = true) }
            runCatching {
                if (_uiState.value.isMovieWatched) {
                    watchProgressRepository.removeFromHistory(_effectiveContentId.value, videoId = resolveFallbackVideoId())
                    showMessage(localizedContext.getString(R.string.detail_movie_marked_unwatched))
                } else {
                    watchProgressRepository.markAsCompleted(buildCompletedMovieProgress(meta))
                    showMessage(localizedContext.getString(R.string.detail_movie_marked_watched))
                }
            }.onFailure { error ->
                showMessage(
                    message = error.message ?: context.getString(com.nuvio.tv.R.string.detail_error_update_watched_failed),
                    isError = true
                )
            }
            _uiState.update { it.copy(isMovieWatchedPending = false) }
        }
    }

    private fun toggleSeriesWatched(meta: Meta) {
        val markWatched = !_uiState.value.isMovieWatched
        viewModelScope.launch {
            _uiState.update { it.copy(isMovieWatchedPending = true) }
            val targets = meta.watchableEpisodes().filter { video ->
                val key = video.season!! to video.episode!!
                val watched = _uiState.value.episodeProgressMap[key]?.isCompleted() == true ||
                    key in _uiState.value.watchedEpisodes
                watched != markWatched
            }
            val keys = targets.map { it.season!! to it.episode!! }.toSet()
            if (markWatched) {
                _optimisticUnmarks -= keys
                _optimisticMarks += keys
            } else {
                _optimisticMarks -= keys
                _optimisticUnmarks += keys
            }
            runCatching {
                if (targets.isEmpty()) return@runCatching
                if (markWatched) {
                    watchProgressRepository.markAsCompletedBatch(
                        targets.map { buildCompletedEpisodeProgress(meta, it) }
                    )
                } else {
                    watchProgressRepository.removeFromHistoryBatch(
                        contentId = _effectiveContentId.value,
                        videoId = resolveFallbackVideoId(),
                        episodes = targets.map { Triple(it.season!!, it.episode!!, it.id) }
                    )
                }
            }.onSuccess {
                showMessage(
                    localizedContext.getString(
                        if (markWatched) R.string.detail_movie_marked_watched else R.string.detail_movie_marked_unwatched
                    )
                )
            }.onFailure { error ->
                showMessage(
                    message = error.message ?: context.getString(com.nuvio.tv.R.string.detail_error_update_watched_failed),
                    isError = true
                )
            }
            _uiState.update { it.copy(isMovieWatchedPending = false) }
            reevaluateSeriesWatchedBadge()
        }
    }

    private fun toggleEpisodeWatched(video: Video) {
        val meta = _uiState.value.meta ?: return
        val season = video.season ?: return
        val episode = video.episode ?: return
        val pendingKey = episodePendingKey(video)
        if (_uiState.value.episodeWatchedPendingKeys.contains(pendingKey)) return

        seasonSelectionMode = seasonSelectionMode.afterEpisodeWatchedChange()
        viewModelScope.launch {
            _uiState.update {
                it.copy(episodeWatchedPendingKeys = it.episodeWatchedPendingKeys + pendingKey)
            }

            val isWatched = _uiState.value.episodeProgressMap[season to episode]?.isCompleted() == true
                || _uiState.value.watchedEpisodes.contains(season to episode)
            runCatching {
                if (isWatched) {
                    _optimisticMarks -= season to episode
                    _optimisticUnmarks += season to episode
                    watchProgressRepository.removeFromHistory(_effectiveContentId.value, videoId = video.id, season = season, episode = episode)
                    showMessage(localizedContext.getString(R.string.detail_episode_marked_unwatched))
                } else {
                    _optimisticUnmarks -= season to episode
                    _optimisticMarks += season to episode
                    watchProgressRepository.markAsCompleted(buildCompletedEpisodeProgress(meta, video))
                    showMessage(localizedContext.getString(R.string.detail_episode_marked_watched))
                }
            }.onFailure { error ->
                showMessage(
                    message = error.message ?: context.getString(com.nuvio.tv.R.string.detail_error_update_episode_watched_failed),
                    isError = true
                )
            }

            _uiState.update {
                it.copy(episodeWatchedPendingKeys = it.episodeWatchedPendingKeys - pendingKey)
            }
        }
    }

    /**
     * Writes an episode the account already watched into the open rewatch run.
     *
     * The mark goes through the same history write as a first watch; Simkl turns a mark of an
     * already watched episode into a repeat viewing and pins the run the account holds. The local
     * watched state does not change, so the episode stays watched after the mark.
     */
    private fun markEpisodeRewatched(video: Video) {
        val meta = _uiState.value.meta ?: return
        val season = video.season ?: return
        val episode = video.episode ?: return
        val pendingKey = episodePendingKey(video)
        if (_uiState.value.episodeWatchedPendingKeys.contains(pendingKey)) return

        seasonSelectionMode = seasonSelectionMode.afterEpisodeWatchedChange()
        viewModelScope.launch {
            _uiState.update {
                it.copy(episodeWatchedPendingKeys = it.episodeWatchedPendingKeys + pendingKey)
            }
            runCatching {
                // Only Simkl hears about this one: a rewatch is its concept, and the shared mark
                // path would also write the viewing to Trakt or MDBList.
                val media = buildTrackingMediaReference(
                    contentType = meta.apiType,
                    parentMetaId = _effectiveContentId.value,
                    videoId = video.id,
                    title = meta.name,
                    releaseInfo = meta.releaseInfo,
                    seasonNumber = season,
                    episodeNumber = episode,
                    episodeTitle = video.title
                )
                val result = simklTrackingHistoryWriter.addToHistory(
                    profileId = profileManager.activeProfileId.value,
                    // The user picked the rewatch action, so the write says so. The writer still
                    // owns the mode and plan gate and pins the open run only where it can take one.
                    items = listOf(TrackingHistoryItem(media = media, isRewatch = true))
                )
                check(result.notFoundCount == 0) { "Simkl did not match the episode" }
                val rewatchStatus = result.resolutions
                    .firstOrNull { resolution -> resolution.rewatchStatus != null }
                    ?.rewatchStatus
                    ?.trim()
                    ?.lowercase()
                when {
                    simklHistoryRewatchWasRecorded(rewatchStatus, result.addedCount) -> showMessage(
                        localizedContext.getString(R.string.detail_episode_marked_rewatched)
                    )
                    rewatchStatus == "too_soon" -> showMessage(
                        message = localizedContext.getString(R.string.detail_rewatch_too_soon),
                        isError = true
                    )
                    // A history write inside the 2-day gap can still echo the active session, so
                    // the missing added episode, not the status alone, says it did not book it.
                    else -> showMessage(
                        message = localizedContext.getString(R.string.detail_rewatch_not_recorded),
                        isError = true
                    )
                }
            }.onFailure { error ->
                showMessage(
                    message = error.message ?: context.getString(com.nuvio.tv.R.string.detail_error_update_episode_watched_failed),
                    isError = true
                )
            }
            // The writer reads the run this write opened or extended back from the sessions and
            // adopts it, so a second full sync here would only duplicate that read.
            _uiState.update {
                it.copy(episodeWatchedPendingKeys = it.episodeWatchedPendingKeys - pendingKey)
            }
        }
    }

    /**
     * Drops the visible rewatch of an episode without touching its original watch.
     *
     * The removal names the rewatch session the episode belongs to, so Simkl deletes only that
     * viewing. The writer reads the session from the account snapshot; when it cannot name one, no
     * request is sent.
     */
    private fun unmarkEpisodeRewatched(video: Video) {
        val meta = _uiState.value.meta ?: return
        val season = video.season ?: return
        val episode = video.episode ?: return
        val pendingKey = episodePendingKey(video)
        if (_uiState.value.episodeWatchedPendingKeys.contains(pendingKey)) return

        seasonSelectionMode = seasonSelectionMode.afterEpisodeWatchedChange()
        viewModelScope.launch {
            _uiState.update {
                it.copy(episodeWatchedPendingKeys = it.episodeWatchedPendingKeys + pendingKey)
            }
            runCatching {
                val media = buildTrackingMediaReference(
                    contentType = meta.apiType,
                    parentMetaId = _effectiveContentId.value,
                    videoId = video.id,
                    title = meta.name,
                    releaseInfo = meta.releaseInfo,
                    seasonNumber = season,
                    episodeNumber = episode,
                    episodeTitle = video.title
                )
                val result = simklTrackingHistoryWriter.removeRewatchFromHistory(
                    profileId = profileManager.activeProfileId.value,
                    items = listOf(media)
                )
                check(result != null && result.notFoundCount == 0) {
                    "Simkl did not find the rewatch to remove"
                }
                // The committed receipt dropped the episode from the running session; re-read the
                // set so the original watch loses its R marker at once.
                refreshRewatchEpisodes()
                showMessage(localizedContext.getString(R.string.detail_episode_marked_not_rewatched))
            }.onFailure { error ->
                showMessage(
                    message = error.message ?: context.getString(R.string.detail_error_update_episode_watched_failed),
                    isError = true
                )
            }
            // The removed viewing is not gone from the snapshot until a read sees it; re-deriving
            // only re-reads what is already stored.
            runCatching {
                delay(1_500)
                simklSyncRepository.refresh(TrackingRefreshIntent.USER_INITIATED)
            }.onFailure { error ->
                Log.w(TAG, "Could not refresh Simkl after a rewatch removal", error)
            }
            _uiState.update {
                it.copy(episodeWatchedPendingKeys = it.episodeWatchedPendingKeys - pendingKey)
            }
        }
    }

    fun isSeasonFullyWatched(season: Int): Boolean {
        val state = _uiState.value
        val meta = state.meta ?: return false
        // For "other" type, use episodesForSeason which has synthetic season/episode.
        // For regular series, use meta.videos to support checking any season.
        val episodes = if (meta.apiType.equals("other", ignoreCase = true)) {
            state.episodesForSeason.filter { it.season == season && it.episode != null }
        } else {
            meta.videos.filter { it.season == season && it.episode != null }
        }
        if (episodes.isEmpty()) return false
        return episodes.all { video ->
            val s = video.season ?: return@all false
            val e = video.episode ?: return@all false
            state.episodeProgressMap[s to e]?.isCompleted() == true
                || state.watchedEpisodes.contains(s to e)
        }
    }

    private fun markSeasonWatched(season: Int) {
        val meta = _uiState.value.meta ?: return
        seasonSelectionMode = SeasonSelectionMode.MANUAL
        viewModelScope.launch {
            val episodes = if (meta.apiType.equals("other", ignoreCase = true)) {
                _uiState.value.episodesForSeason.filter { it.season == season && it.episode != null }
            } else {
                meta.videos.filter { it.season == season && it.episode != null }
            }
            val unwatched = episodes.filter { video ->
                val s = video.season!!
                val e = video.episode!!
                val isWatched = _uiState.value.episodeProgressMap[s to e]?.isCompleted() == true
                    || _uiState.value.watchedEpisodes.contains(s to e)
                !isWatched
            }
            if (unwatched.isEmpty()) {
                showMessage(localizedContext.getString(R.string.detail_all_episodes_watched))
                return@launch
            }

            val optimisticKeys = unwatched.map { it.season!! to it.episode!! }.toSet()
            _optimisticUnmarks -= optimisticKeys
            _optimisticMarks += optimisticKeys

            val pendingKeys = unwatched.map { episodePendingKey(it) }.toSet()
            _uiState.update {
                it.copy(episodeWatchedPendingKeys = it.episodeWatchedPendingKeys + pendingKeys)
            }

            runCatching {
                val progressList = unwatched.map { buildCompletedEpisodeProgress(meta, it) }
                watchProgressRepository.markAsCompletedBatch(progressList)
            }.onFailure { error ->
                Log.w(TAG, "Failed to batch mark season $season as watched: ${error.message}")
            }

            _uiState.update {
                it.copy(episodeWatchedPendingKeys = it.episodeWatchedPendingKeys - pendingKeys)
            }
            reevaluateSeriesWatchedBadge()
            showMessage(localizedContext.getString(R.string.detail_marked_episodes_watched, unwatched.size))
        }
    }

    private fun markSeasonUnwatched(season: Int) {
        val meta = _uiState.value.meta ?: return
        seasonSelectionMode = SeasonSelectionMode.MANUAL
        viewModelScope.launch {
            val episodes = if (meta.apiType.equals("other", ignoreCase = true)) {
                _uiState.value.episodesForSeason.filter { it.season == season && it.episode != null }
            } else {
                meta.videos.filter { it.season == season && it.episode != null }
            }
            val watched = episodes.filter { video ->
                val s = video.season!!
                val e = video.episode!!
                _uiState.value.episodeProgressMap[s to e]?.isCompleted() == true
                    || _uiState.value.watchedEpisodes.contains(s to e)
            }
            if (watched.isEmpty()) {
                showMessage(localizedContext.getString(R.string.detail_no_watched_episodes))
                return@launch
            }

            val optimisticKeys = watched.map { it.season!! to it.episode!! }.toSet()
            _optimisticMarks -= optimisticKeys
            _optimisticUnmarks += optimisticKeys

            val pendingKeys = watched.map { episodePendingKey(it) }.toSet()
            _uiState.update {
                it.copy(episodeWatchedPendingKeys = it.episodeWatchedPendingKeys + pendingKeys)
            }

            runCatching {
                val episodeTriples = watched.map { Triple(it.season!!, it.episode!!, it.id) }
                watchProgressRepository.removeFromHistoryBatch(
                    contentId = _effectiveContentId.value,
                    videoId = resolveFallbackVideoId(),
                    episodes = episodeTriples
                )
            }.onFailure { error ->
                Log.w(TAG, "Failed to batch unmark season $season: ${error.message}")
            }

            _uiState.update {
                it.copy(episodeWatchedPendingKeys = it.episodeWatchedPendingKeys - pendingKeys)
            }
            reevaluateSeriesWatchedBadge()
            showMessage(localizedContext.getString(R.string.detail_marked_episodes_unwatched, watched.size))
        }
    }

    private fun markPreviousEpisodesWatched(video: Video) {
        val meta = _uiState.value.meta ?: return
        val targetSeason = video.season ?: return
        val targetEpisode = video.episode ?: return

        viewModelScope.launch {
            val previous = if (meta.apiType.equals("other", ignoreCase = true)) {
                _uiState.value.episodesForSeason.filter { v ->
                    v.season == targetSeason && v.episode != null && v.episode < targetEpisode
                }
            } else {
                meta.videos.filter { v ->
                    v.season == targetSeason && v.episode != null && v.episode < targetEpisode
                }
            }
            val unwatched = previous.filter { v ->
                val s = v.season!!
                val e = v.episode!!
                val isWatched = _uiState.value.episodeProgressMap[s to e]?.isCompleted() == true
                    || _uiState.value.watchedEpisodes.contains(s to e)
                !isWatched
            }
            if (unwatched.isEmpty()) {
                showMessage(localizedContext.getString(R.string.detail_all_previous_watched))
                return@launch
            }

            seasonSelectionMode = seasonSelectionMode.afterEpisodeWatchedChange()
            val optimisticKeys = unwatched.map { it.season!! to it.episode!! }.toSet()
            _optimisticUnmarks -= optimisticKeys
            _optimisticMarks += optimisticKeys

            val pendingKeys = unwatched.map { episodePendingKey(it) }.toSet()
            _uiState.update {
                it.copy(episodeWatchedPendingKeys = it.episodeWatchedPendingKeys + pendingKeys)
            }

            runCatching {
                val progressList = unwatched.map { buildCompletedEpisodeProgress(meta, it) }
                watchProgressRepository.markAsCompletedBatch(progressList)
            }.onFailure { error ->
                Log.w(TAG, "Failed to batch mark previous episodes as watched: ${error.message}")
            }

            _uiState.update {
                it.copy(episodeWatchedPendingKeys = it.episodeWatchedPendingKeys - pendingKeys)
            }
            reevaluateSeriesWatchedBadge()
            showMessage(localizedContext.getString(R.string.detail_marked_previous_watched, unwatched.size))
        }
    }

    private fun markPreviousSeasonsWatched(targetSeason: Int) {
        val meta = _uiState.value.meta ?: return
        seasonSelectionMode = SeasonSelectionMode.MANUAL
        viewModelScope.launch {
            val episodes = if (meta.apiType.equals("other", ignoreCase = true)) {
                _uiState.value.episodesForSeason.filter { it.season != null && it.season < targetSeason && it.season > 0 && it.episode != null }
            } else {
                meta.videos.filter { it.season != null && it.season < targetSeason && it.season > 0 && it.episode != null }
            }
            val unwatched = episodes.filter { video ->
                val s = video.season!!
                val e = video.episode!!
                val isWatched = _uiState.value.episodeProgressMap[s to e]?.isCompleted() == true
                    || _uiState.value.watchedEpisodes.contains(s to e)
                !isWatched
            }
            if (unwatched.isEmpty()) {
                showMessage(localizedContext.getString(R.string.detail_all_previous_seasons_watched))
                return@launch
            }

            val optimisticKeys = unwatched.map { it.season!! to it.episode!! }.toSet()
            _optimisticUnmarks -= optimisticKeys
            _optimisticMarks += optimisticKeys

            val pendingKeys = unwatched.map { episodePendingKey(it) }.toSet()
            _uiState.update {
                it.copy(episodeWatchedPendingKeys = it.episodeWatchedPendingKeys + pendingKeys)
            }

            runCatching {
                val progressList = unwatched.map { buildCompletedEpisodeProgress(meta, it) }
                watchProgressRepository.markAsCompletedBatch(progressList)
            }.onFailure { error ->
                Log.w(TAG, "Failed to batch mark previous seasons as watched: ${error.message}")
            }

            _uiState.update {
                it.copy(episodeWatchedPendingKeys = it.episodeWatchedPendingKeys - pendingKeys)
            }
            reevaluateSeriesWatchedBadge()
            showMessage(localizedContext.getString(R.string.detail_marked_episodes_watched, unwatched.size))
        }
    }

    private fun resolveFallbackVideoId(): String? {
        val meta = _uiState.value.meta ?: return null
        return meta.imdbId?.takeIf { it != itemId && it.isNotBlank() }
    }

    private fun buildCompletedMovieProgress(meta: Meta): WatchProgress {
        return WatchProgress(
            contentId = _effectiveContentId.value,
            contentType = meta.apiType,
            name = meta.name,
            poster = meta.poster,
            backdrop = meta.backdropUrl,
            logo = meta.logo,
            videoId = meta.id,
            season = null,
            episode = null,
            episodeTitle = null,
            position = 1L,
            duration = 1L,
            lastWatched = System.currentTimeMillis(),
            progressPercent = 100f
        )
    }

    private fun buildCompletedEpisodeProgress(meta: Meta, video: Video): WatchProgress {
        val runtimeMs = video.runtime?.toLong()?.times(60_000L) ?: 1L
        return WatchProgress(
            contentId = _effectiveContentId.value,
            contentType = meta.apiType,
            name = meta.name,
            poster = meta.poster,
            backdrop = video.thumbnail ?: meta.backdropUrl,
            logo = meta.logo,
            videoId = video.id,
            season = video.season,
            episode = video.episode,
            episodeTitle = video.title,
            position = runtimeMs,
            duration = runtimeMs,
            lastWatched = System.currentTimeMillis(),
            progressPercent = 100f
        )
    }

    private fun episodePendingKey(video: Video): String {
        return "${video.id}:${video.season ?: -1}:${video.episode ?: -1}"
    }

    private fun showMessage(message: String, isError: Boolean = false) {
        _uiState.update { state ->
            if (state.userMessage == message && state.userMessageIsError == isError) {
                state
            } else {
                state.copy(
                    userMessage = message,
                    userMessageIsError = isError
                )
            }
        }
    }

    private fun clearMessage() {
        _uiState.update { state ->
            if (state.userMessage == null && !state.userMessageIsError) {
                state
            } else {
                state.copy(userMessage = null, userMessageIsError = false)
            }
        }
    }

    private fun extractImdbId(rawId: String?): String? {
        if (rawId.isNullOrBlank()) return null
        val normalized = rawId.trim()
        return if (normalized.startsWith("tt", ignoreCase = true)) {
            normalized.substringBefore(':')
        } else {
            null
        }
    }

    private fun Meta.toLibraryEntryInput(): LibraryEntryInput {
        val year = Regex("(\\d{4})").find(releaseInfo ?: "")
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()
        val parsedIds = parseContentIds(id)
        return LibraryEntryInput(
            itemId = id,
            itemType = apiType,
            title = name,
            year = year,
            traktId = parsedIds.trakt,
            imdbId = parsedIds.imdb,
            tmdbId = parsedIds.tmdb,
            poster = poster,
            posterShape = posterShape,
            background = background,
            logo = logo,
            description = description,
            releaseInfo = releaseInfo,
            imdbRating = imdbRating,
            genres = genres,
            addonBaseUrl = preferredAddonBaseUrl
        )
    }

    fun getNextEpisodeInfo(): String? {
        val nextToWatch = _uiState.value.nextToWatch
        return nextToWatch?.displayText
    }

    // --- Trailer ---

    private fun trailerLookupKey(meta: Meta) = Triple(meta.id, meta.imdbId, meta.trailerYtIds)

    /** The lookup started with the hero stands; it runs again only if it found nothing and the enriched meta adds to it. */
    private fun refreshTrailerForMeta(meta: Meta) {
        if (isServerItem) return
        val key = trailerLookupKey(meta)
        if (key == trailerLookupKey) return
        val earlier = trailerFetchJob
        viewModelScope.launch {
            earlier?.join()
            if (_uiState.value.trailerUrl == null) fetchTrailerUrl()
        }
    }

    /** The Home trailer of this title, still playing, goes on here instead of starting again. */
    private fun takeCarriedTrailer() {
        val carry = trailerPlayerPool.carryFor(itemId) ?: return
        if (isServerItem || !AppFeaturePolicy.inAppTrailerPlaybackEnabled) {
            trailerPlayerPool.dropCarry(itemId)
            return
        }
        trailerCarriedFromHome = true
        trailerHasPlayed = true
        _uiState.update { state ->
            state.copy(trailerUrl = carry.videoUrl, trailerAudioUrl = carry.audioUrl, isTrailerLoading = false)
        }
        setTrailerPlaybackState(
            isPlaying = !carry.playInBackground,
            showControls = false,
            hideLogo = false,
            isBackgroundPlaying = carry.playInBackground
        )
        viewModelScope.launch {
            trailerPlayerPool.expiredCarries.first { it == itemId }
            onCarriedTrailerExpired()
        }
    }

    /** The carried trailer ran out before this page could show it: the page goes on as if nothing was carried. */
    private fun onCarriedTrailerExpired() {
        if (!trailerCarriedFromHome) return
        trailerCarriedFromHome = false
        trailerHasPlayed = false
        setTrailerPlaybackState(isPlaying = false, showControls = false, hideLogo = false)
        _uiState.update { state -> state.copy(trailerUrl = null, trailerAudioUrl = null) }
        fetchTrailerUrl()
    }

    private fun fetchTrailerUrl() {
        if (isServerItem) return
        if (trailerCarriedFromHome) return
        val meta = _uiState.value.meta ?: return
        trailerLookupKey = trailerLookupKey(meta)

        trailerFetchJob?.cancel()
        trailerFetchJob = viewModelScope.launch {
            _uiState.update { state ->
                if (state.isTrailerLoading) state else state.copy(isTrailerLoading = true)
            }

            val year = meta.releaseInfo?.let { info ->
                if (info.isBlank()) null
                else Regex("""\b(19|20)\d{2}\b""").find(info)?.value
            }

            val nativeImdbId = (meta.imdbId ?: meta.id).takeIf { it.matches(Regex("tt\\d+")) }
            val tmdbId = if (AppFeaturePolicy.inAppTrailerPlaybackEnabled && nativeImdbId != null) {
                nativeImdbId
            } else try {
                tmdbService.ensureTmdbId(meta.id, meta.apiType, fallbackImdbId = meta.imdbId)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }

            val inAppSource = if (AppFeaturePolicy.inAppTrailerPlaybackEnabled) {
                val lookup = trailerService.lookupTrailer(
                    title = meta.name,
                    year = year,
                    tmdbId = tmdbId,
                    type = meta.apiType
                )
                lookup.source ?: meta.trailerUrls.firstOrNull()?.let { url ->
                    com.nuvio.tv.data.trailer.TrailerPlaybackSource(videoUrl = url)
                } ?: lookupOwnTrailers(
                    trailerService = trailerService,
                    ytIds = trailerPreviewYtIds(meta.trailerYtIds),
                    standInImdbId = nativeImdbId.takeIf { lookup.definiteMiss },
                    title = meta.name,
                    year = year
                ).source
            } else {
                null
            }
            val externalSource = if (inAppSource == null && !AppFeaturePolicy.youTubeTrailerPlaybackEnabled) {
                val externalUrl = if (AppFeaturePolicy.externalTrailerPlaybackEnabled) {
                    trailerService.getExternalTrailerUrl(
                        tmdbId = tmdbId,
                        type = meta.apiType
                    ) ?: meta.trailerUrls.firstOrNull() ?: meta.trailerYtIds.firstOrNull()?.let { ytId ->
                        "https://www.youtube.com/watch?v=$ytId"
                    }
                } else {
                    null
                }
                externalUrl?.let { com.nuvio.tv.data.trailer.TrailerPlaybackSource(videoUrl = it) }
            } else {
                null
            }
            trailerUrlIsExternal = inAppSource == null && externalSource != null
            val source = inAppSource ?: externalSource
            val url = source?.videoUrl
            val audioUrl = source?.audioUrl

            _uiState.update { state ->
                if (state.trailerUrl == url &&
                    state.trailerAudioUrl == audioUrl &&
                    !state.isTrailerLoading
                ) {
                    state
                } else {
                    state.copy(
                        trailerUrl = url,
                        trailerAudioUrl = audioUrl,
                        isTrailerLoading = false
                    )
                }
            }

            if (url != null && isPlayButtonFocused && AppFeaturePolicy.inAppTrailerPlaybackEnabled && !trailerUrlIsExternal) {
                startIdleTimer()
            }
        }
    }

    private fun observeTrailerPlaybackFailures() {
        viewModelScope.launch {
            TrailerPlaybackFailures.events.collect { failedUrl ->
                val state = _uiState.value
                when (failedUrl) {
                    state.sharedTrailerUrl -> retryFailedSharedTrailer(state.selectedSharedTrailer)
                    state.trailerUrl -> retryFailedTrailer(failedUrl)
                }
            }
        }
    }

    private suspend fun retryFailedTrailer(failedUrl: String) {
        val now = System.currentTimeMillis()
        if (retryTrailerPreviewAfterFailure(trailerPlaybackRetriedAt, itemId, failedUrl, now)) {
            fetchTrailerUrl()
            trailerFetchJob?.join()
            val retriedUrl = _uiState.value.trailerUrl
            if (retriedUrl != null && retriedUrl != failedUrl) return
        }
        val state = _uiState.value
        if (state.isTrailerPlaying || state.isBackgroundTrailerPlaying) handleTrailerEnded()
    }

    private fun retryFailedSharedTrailer(trailer: MetaTrailer?) {
        trailer ?: return
        if (sharedTrailerRetriedYtId != trailer.ytId) {
            sharedTrailerRetriedYtId = trailer.ytId
            handleSharedTrailerSelected(trailer)
            return
        }
        _uiState.update { state ->
            state.copy(
                isSharedTrailerLoading = false,
                sharedTrailerUrl = null,
                sharedTrailerAudioUrl = null,
                sharedTrailerErrorMessage = localizedContext.getString(R.string.detail_trailer_error)
            )
        }
    }

    private fun startIdleTimer() {
        idleTimerJob?.cancel()
        if (!AppFeaturePolicy.inAppTrailerPlaybackEnabled || trailerUrlIsExternal) return

        val state = _uiState.value
        if (state.trailerUrl == null || state.isTrailerPlaying || state.isBackgroundTrailerPlaying) return
        if (!trailerAutoplayEnabled) return
        if (trailerHasPlayed) return
        if (!isPlayButtonFocused) return

        idleTimerJob = viewModelScope.launch {
            delay(trailerDelayMs)
            setTrailerPlaybackState(
                isPlaying = !trailerPlayInBackground,
                showControls = false,
                hideLogo = false,
                isBackgroundPlaying = trailerPlayInBackground
            )
        }
    }

    private fun handlePlayButtonFocused() {
        if (isPlayButtonFocused) return
        isPlayButtonFocused = true
        startIdleTimer()
    }

    private fun handleUserInteraction() {
        val state = _uiState.value
        val shouldStopAutoTrailer = state.isTrailerPlaying && !state.showTrailerControls
        val hasActiveIdleTimer = idleTimerJob?.isActive == true
        if (!isPlayButtonFocused && !hasActiveIdleTimer && !shouldStopAutoTrailer) {
            return
        }

        idleTimerJob?.cancel()
        isPlayButtonFocused = false

        if (shouldStopAutoTrailer) {
            trailerHasPlayed = true
            setTrailerPlaybackState(
                isPlaying = false,
                showControls = false,
                hideLogo = false
            )
        }
    }

    private fun handleLifecyclePause() {
        detailsResumed.value = false
        playbackStopsWhenLeft = screensaverController.playbackStops.value
        streamPrefetchJob?.cancel()
        com.nuvio.tv.core.stream.StreamPrefetchCache.cancelPending()
        lastStreamPrefetchKey = null
        idleTimerJob?.cancel()
        isPlayButtonFocused = false
        dismissSharedTrailerOverlay()
        val state = _uiState.value
        if ((state.isTrailerPlaying && !state.showTrailerControls) || state.isBackgroundTrailerPlaying) {
            trailerHasPlayed = true
            setTrailerPlaybackState(isPlaying = false, showControls = false, hideLogo = false)
        }
    }

    /**
     * Returning to this page from the player is an in-app navigation, so the
     * app never went through MainActivity.onResume and the connected tracking
     * providers were never asked to re-pull. Under a remote Watch Progress
     * source getAllEpisodeProgress is provider-projected, so an episode just
     * completed in the player does not surface until the next provider refresh
     * - leaving nextToWatch (and the hero source-line prefetch keyed off it)
     * stale on the episode just watched. Mirror MainActivity.onResume's refresh
     * here so the completion is pulled and the existing
     * observeWatchProgress -> calculateNextToWatch -> stream-prefetch cascade
     * re-runs for the new target. A no-op under a local source (no
     * authenticated providers to refresh).
     */
    private fun handleLifecycleResume() {
        detailsResumed.value = true
        if (!trackerRefreshOnReturn(playbackStopsWhenLeft, screensaverController.playbackStops.value)) return
        viewModelScope.launch {
            trackingProgressRefreshCoordinator.refreshConnected(TrackingRefreshIntent.INVALIDATED)
        }
    }

    private fun handleTrailerButtonClick() {
        val state = _uiState.value
        if (state.trailerUrl.isNullOrBlank()) return
        if (!AppFeaturePolicy.inAppTrailerPlaybackEnabled || trailerUrlIsExternal) {
            openExternalTrailer(state.trailerUrl)
            return
        }
        idleTimerJob?.cancel()
        isPlayButtonFocused = false
        setTrailerPlaybackState(
            isPlaying = true,
            showControls = true,
            hideLogo = true
        )
    }

    private fun handlePlaybackRequested() {
        idleTimerJob?.cancel()
        isPlayButtonFocused = false
        trailerHasPlayed = true
        val state = _uiState.value
        if (state.isTrailerPlaying || state.isBackgroundTrailerPlaying) {
            setTrailerPlaybackState(isPlaying = false, showControls = false, hideLogo = false)
        }
    }

    private fun handleTrailerEnded() {
        trailerHasPlayed = true
        isPlayButtonFocused = false
        setTrailerPlaybackState(
            isPlaying = false,
            showControls = false,
            hideLogo = false
        )
    }

    private fun handleTrailerBackPress() {
        val continueInBackground = shouldContinueTrailerInBackgroundOnBack(
            isTrailerPlaying = _uiState.value.isTrailerPlaying,
            autoplayEnabled = trailerAutoplayEnabled,
            playInBackground = trailerPlayInBackground
        )
        if (!continueInBackground) {
            handleTrailerEnded()
            return
        }
        // Hand the running trailer back to the detail page without restarting it.
        trailerHasPlayed = true
        isPlayButtonFocused = false
        idleTimerJob?.cancel()
        setTrailerPlaybackState(
            isPlaying = false,
            showControls = false,
            hideLogo = false,
            isBackgroundPlaying = true
        )
    }

    private fun handleSharedTrailerSelected(trailer: MetaTrailer) {
        val ytId = trailer.ytId?.trim().orEmpty()
        val directUrl = trailer.url?.trim()?.takeIf { ytId.isBlank() && it.isNotBlank() }
        if (ytId.isBlank() && directUrl == null) {
            _uiState.update { state ->
                state.copy(
                    isSharedTrailerOverlayVisible = true,
                    isSharedTrailerLoading = false,
                    sharedTrailerUrl = null,
                    sharedTrailerAudioUrl = null,
                    sharedTrailerErrorMessage = localizedContext.getString(R.string.detail_trailer_error),
                    selectedSharedTrailer = trailer
                )
            }
            return
        }

        val playsInApp = AppFeaturePolicy.inAppTrailerPlaybackEnabled &&
            (directUrl != null || AppFeaturePolicy.youTubeTrailerPlaybackEnabled)
        if (!playsInApp && AppFeaturePolicy.externalTrailerPlaybackEnabled) {
            openExternalTrailer(directUrl ?: "https://www.youtube.com/watch?v=$ytId")
            return
        }

        idleTimerJob?.cancel()
        isPlayButtonFocused = false
        if (_uiState.value.isTrailerPlaying || _uiState.value.isBackgroundTrailerPlaying) {
            setTrailerPlaybackState(
                isPlaying = false,
                showControls = false,
                hideLogo = false
            )
        }

        if (directUrl != null) {
            _uiState.update { state ->
                state.copy(
                    isSharedTrailerOverlayVisible = true,
                    isSharedTrailerLoading = false,
                    sharedTrailerUrl = directUrl,
                    sharedTrailerAudioUrl = null,
                    sharedTrailerErrorMessage = null,
                    selectedSharedTrailer = trailer
                )
            }
            return
        }

        _uiState.update { state ->
            state.copy(
                isSharedTrailerOverlayVisible = true,
                isSharedTrailerLoading = true,
                sharedTrailerUrl = null,
                sharedTrailerAudioUrl = null,
                sharedTrailerErrorMessage = null,
                selectedSharedTrailer = trailer
            )
        }

        viewModelScope.launch {
            val meta = _uiState.value.meta
            val year = meta?.releaseInfo?.let { info ->
                if (info.isBlank()) null else Regex("""\b(19|20)\d{2}\b""").find(info)?.value
            }
            val lookup = trailerService.lookupYouTubeTrailer(
                youtubeUrl = "https://www.youtube.com/watch?v=$ytId",
                title = meta?.name,
                year = year
            )
            val source = lookup.source

            _uiState.update { state ->
                if (state.selectedSharedTrailer?.playbackKey != trailer.playbackKey) {
                    state
                } else {
                    state.copy(
                        isSharedTrailerOverlayVisible = true,
                        isSharedTrailerLoading = false,
                        sharedTrailerUrl = source?.videoUrl,
                        sharedTrailerAudioUrl = source?.audioUrl,
                        sharedTrailerErrorMessage = if (source == null) {
                            localizedContext.getString(sharedTrailerErrorRes(lookup.unplayable))
                        } else {
                            null
                        }
                    )
                }
            }
        }
    }

    private fun sharedTrailerErrorRes(reason: YouTubeUnplayableReason?): Int = when (reason) {
        YouTubeUnplayableReason.AGE_RESTRICTED -> R.string.detail_trailer_error_age_restricted
        YouTubeUnplayableReason.UNAVAILABLE -> R.string.detail_trailer_error_unavailable
        YouTubeUnplayableReason.SIGN_IN_REQUIRED -> R.string.detail_trailer_error_sign_in
        null -> R.string.detail_trailer_error
    }

    private fun openExternalTrailer(url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    private fun retrySharedTrailer() {
        _uiState.value.selectedSharedTrailer?.let(::handleSharedTrailerSelected)
    }

    private fun dismissSharedTrailerOverlay() {
        _uiState.update { state ->
            state.copy(
                isSharedTrailerOverlayVisible = false,
                isSharedTrailerLoading = false,
                sharedTrailerUrl = null,
                sharedTrailerAudioUrl = null,
                sharedTrailerErrorMessage = null
            )
        }
    }

    override fun onCleared() {
        super.onCleared()
        trailerPlayerPool.dropCarry(itemId)
        screensaverController.setTrailerWatched(false)
        idleTimerJob?.cancel()
        trailerFetchJob?.cancel()
        nextToWatchJob?.cancel()
    }
}

/** Lays a TMDB enrichment over the add-on's meta, as the settings allow. Pure, so a cached enrichment can be shown at once. */
internal fun mergeEnrichment(meta: Meta, enrichment: TmdbEnrichment, settings: TmdbSettings, isSeries: Boolean): Meta {
    var updated = meta

    if (settings.useArtwork) {
        updated = updated.copy(
            background = enrichment.backdrop ?: updated.background,
            logo = enrichment.logo ?: updated.logo
        )
    }

    if (settings.useBasicInfo) {
        updated = updated.copy(
            name = enrichment.localizedTitle ?: updated.name,
            description = enrichment.description ?: updated.description
        )
        if (enrichment.genres.isNotEmpty()) {
            updated = updated.copy(genres = enrichment.genres)
        }
    }

    if (settings.useDetails) {
        updated = updated.copy(
            runtime = enrichment.runtimeMinutes?.toString() ?: updated.runtime,
            status = enrichment.status ?: updated.status,
            ageRating = enrichment.ageRating ?: updated.ageRating,
            country = enrichment.countries?.joinToString(", ") ?: updated.country,
            language = enrichment.language ?: updated.language
        )
    }

    if (settings.useCredits) {
        val peopleCredits = buildList {
            addAll(enrichment.directorMembers)
            addAll(enrichment.writerMembers)
            addAll(enrichment.castMembers)
        }
            .filter { it.name.isNotBlank() }
            .distinctBy { it.tmdbId ?: (it.name.lowercase() + "|" + (it.character ?: "")) }

        if (peopleCredits.isNotEmpty()) {
            updated = updated.copy(
                castMembers = peopleCredits,
                cast = enrichment.castMembers.takeIf { it.isNotEmpty() }?.map { it.name } ?: updated.cast
            )
        }
        updated = updated.copy(
            director = if (enrichment.director.isNotEmpty()) enrichment.director else updated.director,
            writer = if (enrichment.writer.isNotEmpty()) enrichment.writer else updated.writer
        )
    }

    if (settings.useProductions && enrichment.productionCompanies.isNotEmpty()) {
        updated = updated.copy(productionCompanies = enrichment.productionCompanies)
    }

    if (settings.useNetworks && enrichment.networks.isNotEmpty()) {
        updated = updated.copy(networks = enrichment.networks)
    }

    if (settings.useTrailers && enrichment.trailers.isNotEmpty()) {
        val mergedTrailers = mergeTrailers(
            existing = updated.trailers,
            incoming = enrichment.trailers
        )
        if (mergedTrailers.isNotEmpty()) {
            updated = updated.copy(
                trailers = mergedTrailers,
                trailerYtIds = mergedTrailers.mapNotNull { it.ytId }.distinct(),
                trailerUrls = mergedTrailers.mapNotNull { it.url }.distinct()
            )
        }
    }

    if (settings.useSeasonPosters && isSeries) {
        updated = withTmdbSeasonPosters(updated, enrichment.seasonPosters)
    }

    return updated
}

internal fun mergeTrailers(existing: List<MetaTrailer>, incoming: List<MetaTrailer>): List<MetaTrailer> {
    if (existing.isEmpty()) return incoming.distinctBy { it.playbackKey ?: it.name ?: it.type ?: "" }
    if (incoming.isEmpty()) return existing

    val merged = LinkedHashMap<String, MetaTrailer>()

    fun keyOf(trailer: MetaTrailer): String {
        val yt = trailer.ytId?.trim().orEmpty()
        if (yt.isNotBlank()) return "yt:$yt"
        val url = trailer.url?.trim().orEmpty()
        if (url.isNotBlank()) return "url:$url"
        val fallback = listOf(trailer.name, trailer.type, trailer.lang)
            .joinToString("|") { it?.trim()?.lowercase().orEmpty() }
        return "meta:$fallback"
    }

    incoming.forEach { trailer -> merged.putIfAbsent(keyOf(trailer), trailer) }
    existing.forEach { trailer -> merged.putIfAbsent(keyOf(trailer), trailer) }
    return merged.values.toList()
}

/** TMDB's season posters go on the title itself and replace a poster the add-on put on an episode. */
internal fun withTmdbSeasonPosters(meta: Meta, posters: Map<Int, String>): Meta {
    if (posters.isEmpty()) return meta
    val videos = if (meta.videos.none { it.seasonPoster != null && it.season in posters }) {
        meta.videos
    } else {
        meta.videos.map { video -> posters[video.season]?.let { video.copy(seasonPoster = it) } ?: video }
    }
    return meta.copy(seasonPosters = meta.seasonPosters + posters, videos = videos)
}

/** A search answers the details page's line when it is the page's own, or for the focused episode the line is about. */
internal fun answersHeroLine(focusedEpisode: Boolean, key: String, heroKey: String?): Boolean = !focusedEpisode || key == heroKey

internal fun heroSourceRowFor(
    preSearch: Boolean,
    autoPlayMode: com.nuvio.tv.data.local.StreamAutoPlayMode,
    badges: Boolean
): HeroSourceRow = when {
    !heroSourceLineOn(preSearch, autoPlayMode) -> HeroSourceRow.OFF
    badges -> HeroSourceRow.BADGES
    else -> HeroSourceRow.SIGN
}

internal fun heroSourceLineOn(preSearch: Boolean, autoPlayMode: com.nuvio.tv.data.local.StreamAutoPlayMode): Boolean =
    preSearch && autoPlayMode != com.nuvio.tv.data.local.StreamAutoPlayMode.MANUAL
