package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.tracking.TrackingProviderId
import com.nuvio.tv.data.repository.AddonEventDispatcher
import com.nuvio.tv.data.repository.AddonPlayerAction
import com.nuvio.tv.data.repository.AddonPlayerEventTarget
import android.app.Activity
import androidx.compose.runtime.mutableStateOf
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.audiofx.LoudnessEnhancer
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import com.nuvio.tv.core.player.BitrateAwareLoadControl
import com.nuvio.tv.core.player.LastPlaybackDiagnostics
import com.nuvio.tv.core.debrid.DirectDebridResolver
import com.nuvio.tv.core.debrid.DirectDebridStreamPreparer
import com.nuvio.tv.core.cloud.CloudLibraryPlaybackContext
import com.nuvio.tv.core.cloud.CloudLibraryPlaybackProgressStore
import com.nuvio.tv.core.cloud.CloudLibraryPlaybackSessionStore
import com.nuvio.tv.core.cloud.CloudLibraryRepository
import com.nuvio.tv.core.plugin.PluginManager
import com.nuvio.tv.core.tracking.TrackingMediaReference
import com.nuvio.tv.core.tracking.TrackingScrobbleCoordinator
import com.nuvio.tv.core.torrent.TorrentService
import com.nuvio.tv.data.local.AutoSkipSegmentType
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.data.local.MpvHardwareDecodeMode
import com.nuvio.tv.data.local.MpvDirectDecodeMode
import com.nuvio.tv.data.local.NextEpisodeThresholdMode
import com.nuvio.tv.data.local.AudioDelayRouteDataStore
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.local.DeviceLocalPlayerPreferences
import com.nuvio.tv.data.local.StreamLinkCacheDataStore
import com.nuvio.tv.core.streams.StreamBadgeMatcher
import com.nuvio.tv.data.local.StreamBadgeSettingsDataStore
import com.nuvio.tv.data.local.BingeGroupCacheDataStore
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.data.mediaserver.ServerPlayback
import com.nuvio.tv.data.mediaserver.ServerStreams
import com.nuvio.tv.data.repository.ParentalGuideRepository
import com.nuvio.tv.data.repository.PlaybackIssueErrorInput
import com.nuvio.tv.data.repository.PlaybackIssueReportRepository
import com.nuvio.tv.data.repository.SkipIntroRepository
import com.nuvio.tv.data.repository.SkipInterval
import com.nuvio.tv.data.repository.EpisodeMappingEntry
import com.nuvio.tv.data.repository.TraktEpisodeMappingService
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.domain.repository.StreamRepository
import com.nuvio.tv.domain.repository.WatchProgressRepository
import androidx.media3.session.MediaSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.nuvio.tv.core.util.withAppLocale
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class PlayerRuntimeController(
    context: Context,
    internal val watchProgressRepository: WatchProgressRepository,
    internal val metaRepository: MetaRepository,
    internal val streamRepository: StreamRepository,
    // The binge lookahead needs a ranker to pre-resolve with.
    internal val prefetchSelectionSupplier: com.nuvio.tv.core.stream.PrefetchSelectionSupplier,
    internal val addonRepository: AddonRepository,
    internal val pluginManager: PluginManager,
    internal val subtitleRepository: com.nuvio.tv.domain.repository.SubtitleRepository,
    internal val parentalGuideRepository: ParentalGuideRepository,
    internal val trackingScrobbleCoordinator: TrackingScrobbleCoordinator,
    internal val addonEventDispatcher: AddonEventDispatcher,
    internal val traktEpisodeMappingService: TraktEpisodeMappingService,
    internal val skipIntroRepository: SkipIntroRepository,
    internal val playerSettingsDataStore: PlayerSettingsDataStore,
    internal val deviceLocalPlayerPreferences: DeviceLocalPlayerPreferences,
    internal val streamLinkCacheDataStore: StreamLinkCacheDataStore,
    internal val streamBadgeSettingsDataStore: StreamBadgeSettingsDataStore,
    internal val bingeGroupCacheDataStore: BingeGroupCacheDataStore,
    internal val layoutPreferenceDataStore: com.nuvio.tv.data.local.LayoutPreferenceDataStore,
    internal val episodeShufflePlayback: com.nuvio.tv.core.player.EpisodeShufflePlayback,
    internal val watchedItemsPreferences: com.nuvio.tv.data.local.WatchedItemsPreferences,
    internal val trackPreferenceDataStore: com.nuvio.tv.data.local.TrackPreferenceDataStore,
    internal val audioDelayRouteDataStore: AudioDelayRouteDataStore,
    internal val torrentService: TorrentService,
    internal val torrentSettings: com.nuvio.tv.core.torrent.TorrentSettings,
    internal val tmdbService: com.nuvio.tv.core.tmdb.TmdbService,
    internal val tmdbMetadataService: com.nuvio.tv.core.tmdb.TmdbMetadataService,
    internal val tmdbSettingsDataStore: com.nuvio.tv.data.local.TmdbSettingsDataStore,
    internal val directDebridResolver: DirectDebridResolver,
    internal val youTubeStreamResolver: com.nuvio.tv.core.streams.YouTubeStreamResolver,
    internal val directDebridStreamPreparer: DirectDebridStreamPreparer,
    internal val cloudLibraryRepository: CloudLibraryRepository,
    internal val cloudPlaybackProgressStore: CloudLibraryPlaybackProgressStore,
    internal val cloudPlaybackSessionStore: CloudLibraryPlaybackSessionStore,
    internal val streamBadgePresentation: com.nuvio.tv.core.streams.StreamBadgePresentation,
    internal val debridSettingsDataStore: com.nuvio.tv.data.local.DebridSettingsDataStore,
    internal val streamRulesSource: com.nuvio.tv.core.streamrules.StreamRulesSource,
    internal val playbackIssueReportRepository: PlaybackIssueReportRepository,
    internal val tvRecommendationManager: com.nuvio.tv.core.recommendations.TvRecommendationManager,
    internal val serverPlayback: ServerPlayback,
    internal val serverStreams: ServerStreams,
    internal val usenetSourceSettings: com.nuvio.tv.core.usenet.UsenetSourceSettings,
    internal val profileId: Int,
    internal val savedStateHandle: SavedStateHandle,
    internal val scope: CoroutineScope
) {

    /** Resolved once so every `context.getString(...)` here follows the app language. */
    internal val context: Context = context.withAppLocale()

    companion object {
        private val CONVERTIBLE_DV_PROFILES = setOf("5", "7")
        internal const val TAG = "PlayerViewModel"

        /**
         * The value every LoadControl branch constructs with, at all three
         * construction sites: BitrateAwareLoadControl(retainBackBufferFromKeyframe = true),
         * NuvioExoPlayerPerformanceHelper .setBackBuffer(backBufferMs, true), and the stock
         * branch .setBackBuffer(1_500, true). The persisted user setting is not wired to
         * the engine, so diagnostics must report this rather than the stored flag.
         */
        internal const val ENGINE_RETAIN_BACK_BUFFER_FROM_KEYFRAME = true
        internal const val SWITCH_TRACE_TAG = "SwitchTrace"
        internal const val SWITCH_TRACE_ENABLED = false
        internal const val TRACK_FRAME_RATE_GRACE_MS = 1500L
        internal const val FIRST_FRAME_TIMEOUT_MS = 12_000L
        internal const val TUNNEL_AV_SYNC_CHECK_MS = 1_000L
        internal const val TUNNEL_AV_SYNC_STALL_MS = 5_000L
        internal const val TUNNEL_AV_SYNC_NO_FRAME_MS = 8_000L
        // Stall watchdog: re-seeks past the buffered edge if bufferedPosition stops
        // advancing during STATE_BUFFERING, or rebuilds the player if the buffer is
        // already full. Fires before OkHttp's readTimeout.
        internal const val STALL_WATCHDOG_THRESHOLD_MS = 15_000L
        internal const val STALL_WATCHDOG_POLL_INTERVAL_MS = 1_000L

        // Startup watchdog: covers starting_stream -> first frame. The stall
        // watchdog's remedy is a self-seek and it bails when buffered <= playhead;
        // the first-frame watchdog only arms at STATE_READY. A hang before READY
        // (the vendor Codec2 service wedging during decoder allocation) would
        // otherwise leave an endless spinner with no error. A slow but legitimate
        // first frame can take about 14.5 s from the press.
        internal const val STARTUP_WATCHDOG_TIMEOUT_MS = 20_000L
        // Hard ceiling for extend-on-buffered-progress. Checks land at
        // 20/40/60 s; a re-arm is only granted if another full interval fits
        // inside the ceiling, so 60 s is the latest possible fire.
        internal const val STARTUP_WATCHDOG_CEILING_MS = 60_000L
        internal const val MAX_TIMEOUT_RECOVERY_ATTEMPTS = 2
        internal const val ADDON_SUBTITLE_TRACK_ID_PREFIX = "nuvio-addon-sub:"
    }

    internal data class PendingAudioSelection(
        val language: String?,
        val name: String?,
        val streamUrl: String
    )

    internal data class RememberedTrackSelection(
        val language: String?,
        val name: String?,
        val trackId: String? = null,
        val indexHint: Int? = null,
        val languageIndexHint: Int? = null,
        val isForcedHint: Boolean? = null
    )

    internal sealed class RememberedSubtitleSelection {
        data object Disabled : RememberedSubtitleSelection()
        data class Internal(
            val track: RememberedTrackSelection
        ) : RememberedSubtitleSelection()
        data class Addon(
            val id: String,
            val url: String,
            val language: String,
            val addonName: String
        ) : RememberedSubtitleSelection()
    }

    internal data class TrackPreference(
        val audio: RememberedTrackSelection? = null,
        val subtitle: RememberedSubtitleSelection? = null
    )

    internal data class PendingEngineSwitchTrackPreference(
        val streamUrl: String,
        val preference: TrackPreference,
        val sourceEngine: InternalPlayerEngine
    )

    internal data class ExplicitSubtitleSelectionForEngineSwitch(
        val streamUrl: String,
        val selection: RememberedSubtitleSelection
    )

    internal val navigationArgs = PlayerNavigationArgs.from(savedStateHandle)
    internal val initialStreamUrl: String = navigationArgs.streamUrl
    internal val title: String = navigationArgs.title
    internal val streamName: String? = navigationArgs.streamName
    internal val year: String? = navigationArgs.year
    internal val headersJson: String? = navigationArgs.headersJson
    internal val contentId: String? = navigationArgs.contentId
    internal val contentType: String? = navigationArgs.contentType
    internal val contentName: String? = navigationArgs.contentName
    internal val poster: String? = navigationArgs.poster
    internal val backdrop: String? = navigationArgs.backdrop
    internal val logo: String? = navigationArgs.logo
    internal val videoId: String? = navigationArgs.videoId
    internal val initialSeason: Int? = navigationArgs.initialSeason
    internal val initialEpisode: Int? = navigationArgs.initialEpisode
    internal val initialEpisodeTitle: String? = navigationArgs.initialEpisodeTitle
    internal val launchStartedAtElapsedMs: Long? = navigationArgs.launchStartedAtMs
    internal val rememberedAudioLanguage: String? = navigationArgs.rememberedAudioLanguage
    internal val rememberedAudioName: String? = navigationArgs.rememberedAudioName
    internal val cloudSessionToken: String? = navigationArgs.cloudSessionToken
    internal val mediaSourceFactory = PlayerMediaSourceFactory(context.applicationContext, serverPlayback::isServerSource).apply {
        onStreamRedirected = { requestedUrl, resolvedUrl -> handleStreamRedirect(requestedUrl, resolvedUrl) }
    }

    // Resolved per sample so it follows the player across rebuilds.
    private val bufferedAheadProvider: () -> Long = {
        _exoPlayer?.let { player -> player.bufferedPosition - player.currentPosition } ?: -1L
    }

    // The file rate is the only one every container reports, so the playhead is placed in the
    // file by how far through it is rather than by any declared bitrate.
    private val vodCachePlayheadBytesProvider: () -> Long = {
        val timeline = playbackTimeline.value
        val sizeBytes = currentVideoSize ?: 0L
        if (timeline.duration > 0L && sizeBytes > 0L && timeline.currentPosition > 0L) {
            (sizeBytes.toDouble() * timeline.currentPosition / timeline.duration).toLong()
        } else {
            0L
        }
    }

    /** The screen was timed at another rate than Android reported for this film. */
    internal var refreshMismatch: com.nuvio.tv.core.player.DisplayRefreshMeter.Reading? = null
    internal val vsyncChecks = VsyncCheckState()

    init {
        PlayerMemoryReporter.bufferedAheadProvider = bufferedAheadProvider
        PlayerMediaSourceFactory.vodCachePlayheadBytesProvider = vodCachePlayheadBytesProvider
    }

    // Closed on exit (stopAndRelease) or when the ViewModel is cleared, whichever comes first.
    internal val playerSession = com.nuvio.tv.core.player.PlayerSessionTracker.open()

    internal var currentVideoHash: String? = navigationArgs.videoHash
    internal var currentVideoSize: Long? = navigationArgs.videoSize

    /** The current episode started through binge autoplay; "Generate thumbnails before play" does not hold it. */
    internal var currentEpisodeAutoPlayed: Boolean = false

    /**
     * Expected runtime in minutes from the title's metadata, resolved by the
     * stream screen before the press. Null when unknown; consumers must treat
     * null as "do not judge" rather than as zero.
     *
     * A var, not a val: this controller survives a binge transition, so the value
     * must follow the episode rather than stay pinned to the runtime carried in
     * the original nav args. Every change of episode calls [followEpisodeLength].
     */
    internal var expectedRuntimeMinutes: Int? = navigationArgs.runtimeMinutes

    internal fun followEpisodeLength(video: Video?) {
        expectedRuntimeMinutes = com.nuvio.tv.core.streamrules.TitleKind.minutesFor(video, expectedRuntimeMinutes)
    }

    /** The length streams are ranked with: [video]'s own when it has one, else what is known of the title playing. */
    internal fun rankingRuntimeMs(video: Video? = null): Long? =
        com.nuvio.tv.core.streamrules.TitleKind.lengthMs(video?.runtime?.takeIf { it > 0 } ?: expectedRuntimeMinutes)

    /**
     * One-shot guard for the placeholder probe. STATE_READY fires again after
     * seeks and rebuffers; the probe is about the file, not the moment, so it
     * runs once per play session.
     */
    internal var placeholderProbeDone: Boolean = false
    internal var placeholderRejectedForCurrentStream: Boolean = false
    internal var placeholderDurationRejectSinceMs: Long = 0L
    internal var chosenShortFileNotedUrl: String? = null

    /** The stream whose [currentVideoSize] was measured on the file itself because the add-on listed none. */
    internal var sizeMeasuredUrl: String? = null
    internal var currentFilename: String? = navigationArgs.filename
        ?: streamFilenameFromUrl(initialStreamUrl)
    internal var currentAddonName: String? = navigationArgs.addonName
    internal var currentAddonLogo: String? = navigationArgs.addonLogo
    internal var currentStreamDescription: String? = navigationArgs.streamDescription
    internal var contentLanguage: String? = navigationArgs.contentLanguage
    internal var currentVideoCodec: String? = null
    internal var currentVideoWidth: Int? = null
    internal var currentVideoHeight: Int? = null
    internal var currentVideoBitrate: Int? = null
    @Volatile
    internal var currentStreamUrl: String
    internal var reportedServerUrl: String? = null
    internal var serverAudioChosenByUser = false
    internal var currentStreamResponseHeaders: Map<String, String> = emptyMap()
    internal var currentStreamCacheKey: String? = null
    internal var currentStreamMimeType: String?
    internal var currentHeaders: Map<String, String>
    // ClearKey DRM pairs of the current stream (`kid:key,kid:key`, hex).
    internal var currentClearKeys: String? = navigationArgs.clearKeys

    // MPV decrypts ClearKey in DASH and MP4 only, with hex kid:key pairs; other ClearKey streams cannot leave ExoPlayer.
    internal val clearKeysNeedExoPlayer: Boolean
        get() = currentClearKeys?.let { !ClearKeyMpvPolicy.mpvCanPlay(it, currentStreamMimeType) } ?: false
    // The engine the current ClearKey stream started on, so a settings change does not relabel it.
    internal var clearKeyStartEngine: InternalPlayerEngine = InternalPlayerEngine.EXOPLAYER
    internal var streamSubtitles: List<Subtitle> = emptyList()

    init {
        val initialPlaybackRequest = PlayerMediaSourceFactory.normalizePlaybackRequest(
            initialStreamUrl,
            PlayerMediaSourceFactory.parseHeaders(headersJson)
        )
        currentStreamUrl = initialPlaybackRequest.url
        SlowStartServer.noteStream(
            initialPlaybackRequest.url,
            navigationArgs.streamName,
            navigationArgs.streamDescription,
            navigationArgs.addonName
        )
        currentStreamMimeType = PlayerMediaSourceFactory.inferMimeType(
            url = initialPlaybackRequest.url,
            filename = currentFilename,
            responseHeaders = currentStreamResponseHeaders,
            declaredType = navigationArgs.streamType
        )
        currentHeaders = initialPlaybackRequest.headers
        streamSubtitles = StreamSidecarSubtitles.forUrl(initialStreamUrl)
            .ifEmpty { StreamSidecarSubtitles.forUrl(currentStreamUrl) }
    }

    /** URL opened from the reuse-last-link cache; it is refetched after a playback error even without a token. */
    internal var linkCacheSourceUrl: String? = currentStreamUrl.takeIf {
        navigationArgs.fromLinkCache && it.isNotBlank() && !it.startsWith("torrent://")
    }

    /** Last URL refetched after a playback error, so a link is refreshed at most once. */
    internal var linkRefreshAttemptedUrl: String? = null
    internal var linkRefreshAttemptedAtMs: Long = 0L

    /** URL picked by auto source selection; only this source falls back to the next match on failure. */
    internal var autoSelectedSourceUrl: String? = currentStreamUrl.takeIf {
        navigationArgs.autoPlayNav && it.isNotBlank() && !it.startsWith("torrent://")
    }
    internal var sourceFallbackAttempts = 0
    internal val sourceFallbackTriedKeys = mutableSetOf<String>()
    internal var sourceFallbackJob: Job? = null
    internal var sourceStartupTimeoutJob: Job? = null

    fun getCurrentStreamUrl(): String = currentStreamUrl
    fun getCurrentHeaders(): Map<String, String> = currentHeaders

    internal var teardownTiming: com.nuvio.tv.core.player.PlayerTeardownTiming? = null
    internal var currentVideoCodecClose: com.nuvio.tv.core.player.VideoCodecClose? = null

    internal val exitState = com.nuvio.tv.core.player.PlayerExitState()

    /** Position and duration at Back, read by the exit's progress save on its own thread instead of the player. */
    @Volatile
    internal var exitPlaybackSnapshot: ExitPlaybackSnapshot? = null

    fun stopAndRelease() {
        com.nuvio.tv.core.player.PlayerExitSlot.shared.runNow(com.nuvio.tv.core.player.PlayerExitSlot.BY_EXIT)
        if (exitState.released) return
        if (_exoPlayer == null) com.nuvio.tv.core.image.PictureMemoryRelease.playerLeftBeforeBuild()
        stopAndRelease(
            com.nuvio.tv.core.player.PlayerTeardownTiming(com.nuvio.tv.core.player.PlayerTeardownTiming.SITE_EXIT),
            PlayerExitCapture.now(this)
        )
    }

    /** Back: playback stops and progress is saved now, the release waits for the screen returned to (MPV: at once). */
    fun stopAndReleaseAfterReturn() {
        // First of all, or the party takes the stop for a pause and stops everybody.
        partyBridge?.leaves()
        if (!leaveNowReleaseAfterReturn()) stopAndRelease()
    }

    internal fun stopAndRelease(timing: com.nuvio.tv.core.player.PlayerTeardownTiming, capture: PlayerExitCapture) {
        leaveWatchElsewhere()
        com.nuvio.tv.core.image.PictureMemoryRelease.cancelDuringFilm()
        sourcePrefetchJob?.cancel()
        sourcePrefetchJob = null
        // Back cancels it itself: a held release would cancel the warm-up of the same source picked again.
        if (!capture.prewarmCancelled) {
            PlayerPlaybackNetworking.cancelSelectedPlaybackPrewarm(currentStreamUrl, currentHeaders)
        }
        streamRepository.stopNextEpisodePluginSearches()
        // The diagnostics record persists at FIRST FRAME, and on a mid-episode
        // back-out no later persist runs at all (the natural-end path is skipped),
        // so under AFR - where the first frame renders during the settle, before
        // MAT engages - the card's audioPath would otherwise stay null.
        // Re-persist once at teardown from the tick-filled field, guarded to the
        // clean-playback case so an error record is never clobbered by a stale
        // 'Played' one.
        val audioPathAtTeardown = capture.audioPath
        // Cache counters only reach the card on a natural finish, so capture them when the user exits too.
        val diagnostics = lastPlaybackDiagnosticsForReport
        if (diagnostics.timestampMs > 0L) {
            val fillAudioPath = diagnostics.result == "Played" && lastPlaybackIssueError == null
            // Only a profile 5 or 7 source that actually converted counts; every other playback
            // still runs the bridge self-test and would otherwise stamp a conversion that never ran.
            val converted = diagnostics.dv7DoviSuccess > 0 &&
                diagnostics.dvSourceProfile in CONVERTIBLE_DV_PROFILES
            val openRebufferMs = if (rebufferStartedAtMs != 0L && !currentRebufferSeekInduced) {
                capture.atElapsedMs - rebufferStartedAtMs
            } else {
                0L
            }
            // The first-frame record has only the first few RPUs; the counts for the whole film are known here.
            val dvSource = diagnostics.dvSourceProfile in CONVERTIBLE_DV_PROFILES
            val rpuDropsAtExit = com.nuvio.tv.core.player.DolbyVisionConversionStats.getRpuDropCount()
            val rpusByModeAtExit = com.nuvio.tv.core.player.DolbyVisionConversionStats.getRpusConvertedByModeLabel()
            if (dvSource && (rpusByModeAtExit != null || rpuDropsAtExit > 0L)) {
                val line = "DV_CONVERSION_END: rpusByMode=${rpusByModeAtExit ?: "none"} rpuDrops=$rpuDropsAtExit"
                android.util.Log.i(TAG, line)
                playbackAnalyticsDiagnostics.recordRawEventLine(line)
            }
            val updated = diagnostics.copy(
                dv7RpuDrops = if (dvSource) rpuDropsAtExit.toInt() else diagnostics.dv7RpuDrops,
                dvRpusByMode = if (dvSource) rpusByModeAtExit ?: diagnostics.dvRpusByMode else diagnostics.dvRpusByMode,
                audioPath = if (fillAudioPath) {
                    audioPathForCardAtClose(diagnostics.audioPath, audioPathAtTeardown, capture.audioFromIec)
                } else {
                    diagnostics.audioPath
                },
                vodCacheStats = mediaSourceFactory.vodCacheStatsLabel(context),
                dvConvertEndedAtMs = if (converted) {
                    capture.atWallMs
                } else {
                    diagnostics.dvConvertEndedAtMs
                }
            ).withRebuffersAtExit(hasRenderedFirstFrame, rebufferCount, rebufferTotalMs, openRebufferMs)
            lastPlaybackDiagnosticsForReport = updated
            scope.launch {
                runCatching { playerSettingsDataStore.setLastPlaybackDiagnostics(updated) }
            }
        }
        mediaSourceFactory.logVodCacheStats()
        PlayerMemoryReporter.stopSampling(context)
        releaseProcessWideReferences()
        mediaSourceFactory.evictCachedSession()
        timing.mark("prep")
        teardownTiming = timing
        try {
            releasePlayer(flushPlaybackState = true, trimBufferInBackground = true)
        } finally {
            teardownTiming = null
        }
        // The line is written by whichever finishes last: this thread or the close on the teardown thread.
        val stillOut = java.util.concurrent.atomic.AtomicInteger(2)
        val handedOff = playerSession.close { spentMs, ranOnMain ->
            timing.offMain(spentMs, ranOnMain)
            if (stillOut.decrementAndGet() == 0) noteTeardownTiming(timing)
        }
        timing.mark("close")
        if (!handedOff || stillOut.decrementAndGet() == 0) noteTeardownTiming(timing)
    }

    // These are process wide, so without this the exited player stays reachable until the next one
    // replaces them; the identity checks keep a player that has already started from losing its own.
    private fun releaseProcessWideReferences() {
        if (PlayerMemoryReporter.bufferedAheadProvider === bufferedAheadProvider) {
            PlayerMemoryReporter.bufferedAheadProvider = null
        }
        if (PlayerMediaSourceFactory.vodCachePlayheadBytesProvider === vodCachePlayheadBytesProvider) {
            PlayerMediaSourceFactory.vodCachePlayheadBytesProvider = null
        }
        val ownAllocator = _loadControl?.allocator
        if (ownAllocator != null && NuvioExoPlayerPerformanceHelper.liveAllocator === ownAllocator) {
            NuvioExoPlayerPerformanceHelper.liveAllocator = null
        }
    }

    internal var currentVideoId: String? = videoId
    internal var currentSeason: Int? = initialSeason
    internal var currentEpisode: Int? = initialEpisode
    internal var currentEpisodeTitle: String? = initialEpisodeTitle

    internal val _uiState = MutableStateFlow(
        PlayerUiState(
            title = title,
            contentName = contentName,
            currentStreamName = streamName,
            currentStreamUrl = currentStreamUrl,
            currentStreamInfoHash = navigationArgs.infoHash,
            currentStreamFileIdx = navigationArgs.fileIdx,
            currentStreamAddonName = navigationArgs.addonName,
            currentStreamDescription = navigationArgs.streamDescription,
            releaseYear = year,
            contentType = contentType,
            backdrop = backdrop,
            logo = logo,
            showLoadingOverlay = true,
            currentSeason = currentSeason,
            currentEpisode = currentEpisode,
            currentVideoId = currentVideoId,
            currentEpisodeTitle = currentEpisodeTitle
        )
    )
    val uiState: StateFlow<PlayerUiState> = _uiState.asStateFlow()

    init {
        observeDisplayRefresh()
        observeOtherTitlesLeft()
        notePlayerPanels()
        scope.launch {
            _uiState
                .map { it.isPlaying }
                .distinctUntilChanged()
                .collect { isPlaying ->
                    com.nuvio.tv.core.recommendations.TvRecommendationManager.isPlaybackActive.value = isPlaying
                }
        }
    }

    internal fun consumePendingExitReason() {
        _uiState.update { it.copy(pendingExitReason = null) }
    }

    internal val _playbackTimeline = MutableStateFlow(PlaybackTimelineState())
    val playbackTimeline: StateFlow<PlaybackTimelineState> = _playbackTimeline.asStateFlow()

    internal val liveWatchClock = LivePlaybackWatchClock()
    internal var livePlaybackLatched: Boolean = false
    internal var mpvDurationGrowth = LivePlaybackUiPolicy.DurationGrowth()

    internal fun updatePlaybackTimeline(
        currentPosition: Long? = null,
        duration: Long = _playbackTimeline.value.duration,
        bufferedPosition: Long = _playbackTimeline.value.bufferedPosition,
        isLive: Boolean = _playbackTimeline.value.isLive,
        watchedDurationMs: Long = _playbackTimeline.value.watchedDurationMs,
        playbackPosition: Long? = currentPosition
    ) {
        if (_uiState.value.isLive != isLive) {
            _uiState.update { it.copy(isLive = isLive) }
            if (isLive) _exoPlayer?.takeIf { it.skipSilenceEnabled }?.skipSilenceEnabled = false
        }
        _playbackTimeline.update {
            it.withPositions(currentPosition, playbackPosition).copy(
                duration = duration.coerceAtLeast(0L),
                bufferedPosition = bufferedPosition.coerceAtLeast(0L),
                isLive = isLive,
                watchedDurationMs = watchedDurationMs.coerceAtLeast(0L)
            )
        }
    }

    internal fun publishPlaybackTimeline(
        currentPosition: Long,
        duration: Long,
        bufferedPosition: Long,
        playerReportsLive: Boolean,
        isPlaying: Boolean,
        playbackPosition: Long = currentPosition
    ) {
        livePlaybackLatched = LivePlaybackUiPolicy.nextLiveLatch(
            playerReportsLive = playerReportsLive,
            previouslyLatched = livePlaybackLatched
        )
        val isLive = LivePlaybackUiPolicy.isLivePlayback(
            playerReportsLive = playerReportsLive,
            contentType = contentType,
            latchedLive = livePlaybackLatched
        )
        val watched = liveWatchClock.watchedDurationMs(
            isLive = isLive,
            isPlaying = isPlaying,
            nowElapsedMs = android.os.SystemClock.elapsedRealtime()
        )
        updatePlaybackTimeline(
            currentPosition = currentPosition,
            duration = duration,
            bufferedPosition = bufferedPosition,
            isLive = isLive,
            watchedDurationMs = watched,
            playbackPosition = playbackPosition
        )
    }

    internal fun resetPlaybackTimeline() {
        livePlaybackLatched = false
        mpvDurationGrowth = LivePlaybackUiPolicy.DurationGrowth()
        liveWatchClock.reset()
        stopScrubGlide()
        pendingPreviewSeekPosition = null
        if (_uiState.value.isLive) {
            _uiState.update { it.copy(isLive = false) }
        }
        _playbackTimeline.value = PlaybackTimelineState()
    }

    internal val nativeVideoSelection = PlayerNativeVideoSelection()
    @Volatile
    internal var _exoPlayer: ExoPlayer? = null
    @Volatile internal var nextEpisodeThumbsLookAtMs = 0L
    @Volatile internal var nextEpisodeThumbsFailedFor: String? = null
    val exoPlayer: ExoPlayer?
        get() = _exoPlayer
    @Volatile var videoAspectRatio: Float = 0f
    @Volatile var exoPlayerView: androidx.media3.ui.PlayerView? = null
    /** Raised to have the screen build a fresh picture view for the running player. */
    val pictureHostEpoch = mutableStateOf(0)
    /** The film waits unopened for the thumbnails screen ([openDeferredFilm]); [deferredOpenAtMs] is where it starts. */
    @Volatile internal var openDeferredForThumbnails = false
    @Volatile internal var deferredOpenAtMs = 0L
    val videoBottomFractionState = mutableStateOf<Float?>(null)
    internal var _loadControl: DefaultLoadControl? = null
    internal var playbackSpeedAwareAudioSink: PlaybackSpeedAwareAudioSink? = null
    /** The stream the current audio sink was built for, so its played state is never put on a newer stream. */
    internal var audioSinkStreamUrl: String? = null
    internal var partyBridge: PartyPlayerBridge? = null

    internal var progressJob: Job? = null
    internal var vodTelemetryJob: Job? = null
    internal var firstFrameWatchdogJob: Job? = null
    internal var tunnelAvSyncWatchdogJob: Job? = null
    internal var pausedOutputCheckJob: Job? = null
    internal var lastOutputChangeForTunnelMs: Long = 0L
    internal var hdmiReturnedAtMs: Long = 0L
    internal var passthroughRetriedReturnAtMs: Long = 0L
    internal var lateVideoWatchJob: Job? = null
    internal var lateVideoBaselineFps: Float? = null
    internal var lateVideoBaselineFormatFps: Float = -1f
    internal var lateVideoLastNotPlayingMs: Long = 0L
    internal var lateVideoResyncPending: Boolean = false
    internal var lateVideoResyncFailed: Boolean = false
    internal var tunnelSeekRecoverJob: Job? = null
    internal var tunnelSeekPictureSeen: Boolean = false
    internal var tunnelFramesReported: Boolean = false
    internal var stallWatchdogJob: Job? = null
    internal var startupWatchdogJob: Job? = null
    internal var preparingLimitJob: Job? = null
    internal val preparingLimitMark = PreparingLimitMark()
    internal var startupWatchdogCardUrl: String? = null
    internal var stallRebuildStreamUrl: String? = null
    internal var stallRebuildPositionMs: Long = 0L
    /** The film whose sound output has listed formats it takes, see [AudioSinkStuckDetector.outputReady]. */
    internal var outputListedFormatsForUrl: String? = null
    internal var seekSourceLogJob: Job? = null
    internal var hideControlsJob: Job? = null
    internal var hideSeekOverlayJob: Job? = null
    internal var watchProgressSaveJob: Job? = null
    internal var seekProgressSyncJob: Job? = null
    internal var frameRateProbeJob: Job? = null
    internal var frameRateProbeToken: Long = 0L
    internal val mkvTimedFrameRate = kotlinx.coroutines.flow.MutableStateFlow<Float?>(null)
    @Volatile internal var mkvFrameTimingToken: Long = 0L
    internal var hideAspectRatioIndicatorJob: Job? = null
    internal var hideStreamSourceIndicatorJob: Job? = null
    internal var hidePlayerEngineSwitchInfoJob: Job? = null
    internal var hideSubtitleDelayOverlayJob: Job? = null
    internal val subtitleDelaySave by lazy { LatestSave(scope, SUBTITLE_DELAY_SAVE_WAIT_MS) }
    internal var subtitleAutoSyncLoadJob: Job? = null
    internal var automaticSubtitleSyncJob: Job? = null // AutoSync hook
    internal var hdmiOutputNoteJob: Job? = null
    internal var autoSyncRunIdCounter: Long = 0L // AutoSync hook
    @Volatile
    internal var autoSyncPlaybackGeneration: Long = 0L // AutoSync hook
    @Volatile
    internal var autoSyncUserIntentGeneration: Long = 0L // AutoSync hook
    internal var activeMpvAutoSyncTrackId: Int? = null // AutoSync hook
    internal var activeLibassAutoSyncTrackId: String? = null // AutoSync hook
    /** mpv: the add-on subtitle download and sub-add in flight, which AutoSync lets land first. */
    internal var mpvAddonSubtitleSelectionJob: Job? = null // AutoSync hook
    /** Which add-on subtitle [mpvAddonSubtitleSelectionJob] is loading. */
    internal var mpvAddonSubtitleSelectionKey: String? = null
    /** ExoPlayer sidecar path: external addon cues without setMediaSource (preserves buffer). */
    internal var sidecarSubtitleJob: Job? = null
    @Volatile
    internal var libassAddonSubtitleJob: Job? = null
    /** ExoPlayer libass external-track path: active add-on ASS/SSA URL loaded via AssHandler.setExternalTrack. */
    @Volatile
    internal var activeLibassExternalSubtitleKey: String? = null
    internal var sidecarGenerationCounter: Long = 0L // AutoSync hook
    internal var activeSidecarGeneration: Long = 0L // AutoSync hook
    @Volatile
    internal var activeSidecarSubtitleKey: String? = null
    /** Original un-retimed cues for the active sidecar URL so repeated upgrades never double-retime. */
    internal var sidecarOriginalTimedCues: List<androidx.media3.extractor.text.CuesWithTiming> = emptyList() // AutoSync hook
    internal var sidecarOriginalSubtitleKey: String? = null // AutoSync hook
    internal var sidecarTimedCues: List<androidx.media3.extractor.text.CuesWithTiming> = emptyList()
        set(value) {
            field = value
            subtitleCueTracker.setPrescannedTexts(
                value.flatMap { it.cues }.mapNotNull { it.text?.toString()?.takeIf(String::isNotBlank) }
            )
        }
    internal val subtitlePresentation = SubtitlePresentation()
    internal val aiSubs = AiSubtitlePlayerState()
    internal val speechSubs = SpeechSubtitlePlayerState()
    internal var lastSidecarCueSignature: Long? = null
    internal var exoSubtitleViewRef: WeakReference<androidx.media3.ui.SubtitleView>? = null
    /** Cancels previous TEXT-track bounce jobs when subtitle delay is adjusted repeatedly. */
    internal var subtitleTimingRefreshJob: Job? = null
    internal var nextEpisodeAutoPlayJob: Job? = null
    internal val nextEpisodeWarmup = NextEpisodeWarmup()
    internal var mixCardPositionMs: Long = 0L
    internal var debridResolveJob: Job? = null
    internal var serverReplacePrepareRunning = false
    internal var stillWatchingPromptJob: Job? = null
    internal var startupLoadingReportJob: Job? = null
    internal var sourceStreamsJob: Job? = null
    internal var sourcePrefetchJob: Job? = null
    internal var streamFallbackSession: com.nuvio.tv.core.player.StreamFallbackSession? = null
    internal var streamFallbackJob: Job? = null
    internal var streamFallbackResumePosition: Long? = null
    internal var streamFallbackStartPaused: Boolean = false
    internal var streamFallbackError: String? = null
    internal var sourceBadgeJob: Job? = null
    internal var sourceFilterFullList: List<com.nuvio.tv.domain.model.Stream> = emptyList()
    internal val sourceList by lazy {
        com.nuvio.tv.ui.screens.stream.StreamListCutter(scope, { it.sourceBadgeMergeKey() }) { recutSourceStreams() }
    }
    internal var sourceThumbnailCopyStreams: List<com.nuvio.tv.domain.model.Stream> = emptyList()
    internal var sourceBadgedAddonNames: Set<String> = emptySet()
    internal var sourceStreamsScope: kotlinx.coroutines.CoroutineScope? = null
    internal var episodeStreamsScope: kotlinx.coroutines.CoroutineScope? = null
    internal var episodeBadgeJob: Job? = null
    internal var sourceChipErrorDismissJob: Job? = null
    internal var sourceStreamsCacheRequestKey: String? = null
    internal var sourceStreamsFetchCompleted: Boolean = false
    /** The list being filled was taken from memory (the stream screen's), not searched for again. */
    internal var sourceStreamsFromMemory: Boolean = false
    /** A partial list was handed over and is shown while the rest loads: the copy search may start on it. */
    internal var sourceCopyListEarly: Boolean = false
    internal var hostActivityRef: WeakReference<Activity>? = null
    internal var initialPlaybackStarted: Boolean = false
    internal var lastPlaybackDiagnosticsForReport: LastPlaybackDiagnostics =
        LastPlaybackDiagnostics.EMPTY
    internal var lastPlaybackIssueError: PlaybackIssueErrorInput? = null
    internal val playbackIssueReportRequestVersion = AtomicLong(0L)
    internal var reportPanelResumeOnClose = false
    internal val watchElsewhere = WatchElsewhereState()
    internal var frameListenerPlayer: Any? = null
    internal val playbackAnalyticsDiagnostics = PlayerPlaybackAnalyticsDiagnostics()
    internal val skippedFrameTally = PlaybackSkippedFrameTally()
    internal val loadingDiagnosticEvents: ArrayDeque<PlayerLoadingDiagnosticEvent> = ArrayDeque()
    internal val loadingDiagnosticRawEventLines: ArrayDeque<String> = ArrayDeque()
    internal val pendingPlaybackRawEventLines: ArrayDeque<String> = ArrayDeque()
    internal var loadingDiagnosticsStartedAtMs: Long = 0L
    internal var currentLoadingPhase: String = "idle"
    internal var currentLoadingPhaseStartedAtMs: Long = 0L
    internal var currentLoadingMessageForReport: String? = null
    internal var currentLoadingProgressForReport: Float? = null
    internal var lastLoadingDiagnosticSignature: String = ""
    internal var startupPhaseSequence: Int = 0

    internal var lastSavedPosition: Long = 0L
    internal val saveThresholdMs = 5000L
    internal var hasMarkedCurrentEpisodeCompleted: Boolean = false
    internal var lastKnownDuration: Long = 0L
    internal var resumeStartToCheck: Long = 0L

    internal var playbackStartedForParentalGuide = false
    internal var hasRenderedFirstFrame = false
        set(value) {
            field = value
            // A later failure is about the source that played, not about one refused before it.
            if (value) certificateRefusedFirst = null
            if (!value) filmDecoderKeptNoted = false
        }
    /** "Dolby Vision decoder kept held" was logged for this play. */
    internal var filmDecoderKeptNoted = false
    // Tunneled playback sets hasRenderedFirstFrame on READY before any frame is decoded.
    internal var tunneledFirstFrameAssumed = false
    // Prevent the previous stream's end from completing the new stream.
    internal var endDetectionArmed = false
    // Ignore EOF until MPV has reported a non-EOF state for this stream.
    internal var mpvEofSeenClear = false
    // Set once the Exo progress loop forced a natural end for a position past duration.
    internal var exoEndOverrunHandled = false
    internal val clipEndHold = com.nuvio.tv.core.formatcheck.FormatCheckClipLoop.EndHold()
    // Set when a load error right at the end of the file was taken as the natural end.
    internal var exoSourceEndReached = false
    internal var shouldEnforceAutoplayOnFirstReady = true

    internal var rebufferCount: Int = 0

    // Wall time (elapsedRealtime) of the last DISCONTINUITY_REASON_SEEK, whether the
    // currently-open buffering episode was seek-induced (excluded from rebuffer stats), and
    // the grace window (seek-induced entries land within a few ms of the stamp, genuine
    // ones seconds later).
    internal var lastSeekWallMs: Long = 0L
    internal var seekReadyLogPending: Boolean = false
    internal var seekReadyLogTargetMs: Long = -1L
    internal var currentRebufferSeekInduced: Boolean = false
    internal val seekRebufferGraceMs: Long = 1_500L

    internal var rebufferTotalMs: Long = 0L
    internal var rebufferStartedAtMs: Long = 0L
    internal val rebufferDelivery = RebufferDelivery()
    /** Back buffer (ms) currently in force, after the first-frame DV7/low-RAM resolution. */
    internal var effectiveBackBufferDurationMs: Int = 0
    /** Custom LoadControl for this playback (null when using stock); used to resolve the back buffer at first frame. */
    internal var currentBitrateAwareLoadControl: BitrateAwareLoadControl? = null
    /** Parallel chunk buffer overhead (MB) currently deducted from the managed buffer budget. */
    internal var currentParallelChunkOverheadMb: Int = 0
    /** Managed custom-buffer budget (MB) sized at build, before the chunk overhead comes off. */
    internal var currentManagedBudgetMb: Int = com.nuvio.tv.ui.screens.settings.MemoryBudget.autoBudgetMb
    internal var bufferMemoryKeeper: com.nuvio.tv.core.player.BufferMemoryKeeper? = null
    internal val pausedMemoryPlan = PausedMemoryPlan()
    // Used only while no keeper is attached; it lends memory to the Automatic speed-up and is never attached itself.
    internal var autoSpeedupLender: com.nuvio.tv.core.player.BufferMemoryKeeper? = null
    /** Back buffer (ms) the user configured, captured at build to restore once DV7 status is known. */
    internal var configuredBackBufferMs: Int = 0
    /** The per-stream listeners registered on the live ExoPlayer, tracked so a
     *  reused instance can drop the previous stream's listeners before re-adding. */
    internal var currentExoPlayerListener: androidx.media3.common.Player.Listener? = null
    internal var currentExoAnalyticsListener: androidx.media3.exoplayer.analytics.AnalyticsListener? = null
    /** Fingerprint of the constructor-baked configuration of the live ExoPlayer;
     *  a transition may reuse the instance only when the fresh derivation matches. */
    internal var lastExoConstructionFingerprint: ExoConstructionFingerprint? = null
    /** The settings last pushed onto the media-source factory, so the chunk-0
     *  pre-start can derive geometry without suspending on the settings Flow. */
    @Volatile internal var lastAppliedPlayerSettings: PlayerSettings? = null
    internal var metaVideos: List<Video> = emptyList()
    internal var playbackShuffleState: com.nuvio.tv.core.player.PlaybackShuffleState? = null
    internal var cloudPlaybackContext: CloudLibraryPlaybackContext? =
        cloudPlaybackSessionStore.load(cloudSessionToken)
    internal var metaGenres: List<String> = emptyList()

    internal fun animeTitle(): Boolean =
        com.nuvio.tv.core.streamrules.TitleKind.isAnime(contentType, metaGenres, contentId)

    /** The stream rules for a title of this show, with what SeaDex lists for it when that is known. */
    internal fun streamRulesFor(videoId: String?, season: Int?, episode: Int?): com.nuvio.tv.core.streamrules.StreamRules =
        streamRulesSource.nowFor(com.nuvio.tv.core.streamrules.TitleRef.of(contentType, contentId, videoId, season, episode, metaGenres, contentLanguage, contentName))

    internal fun airingSeason(season: Int? = currentSeason): Int? =
        com.nuvio.tv.core.streamrules.TitleKind.airingSeason(season, metaVideos)
    internal var metaCountry: String? = null
    internal var metaFetchJob: Job? = null
    internal var nextEpisodeVideo: Video? = null
    internal var nextEpisodePreloadJob: Job? = null
    internal var nextEpisodePreloadTriggered: Boolean = false
    internal val pauseIntent = PauseIntent()
    internal var userPausedManually: Boolean
        get() = pauseIntent.paused
        set(value) { pauseIntent.paused = value }
    internal val pausedByUser: Boolean get() = pauseIntent.pausedByUser
    /** Playback paused by a held scrub, not by the user; resumed when the seek commits. */
    internal var scrubHoldPaused = false
    internal var scrubGlideJob: Job? = null
    internal var scrubGlideForward = true
    internal var seekingMode = com.nuvio.tv.data.local.SeekingMode.BALANCED
    /** Fast seeking: the stepped target the glide follows; null on Gentle and Balanced. */
    internal var scrubStepChase: PlayerScrubRates.StepChase? = null
    internal val scrubHoldClock = ScrubHoldClock()
    internal var scrubTapFrom: Long? = null
    /** Playback position at the first tap of a run of seek taps, until the commit or a hold; null without one. */
    internal var scrubTapBase: Long? = null
    internal val seekSettle = SeekSettle()
    internal var seekSettleJob: Job? = null

    @Volatile
    internal var isInBackground: Boolean = false

    /** True after the system or the TV paused playback through the media session, until play is pressed again. */
    internal var pausedFromOutside: Boolean = false
    internal val onSessionPlayPause: (Boolean) -> Unit = { playing ->
        pausedFromOutside = !playing
        if (!playing && pauseIntent.heldForOutput) userPausedManually = true
    }
    internal var outputGoneJob: Job? = null
    internal var mpvOutputGoneReceiver: android.content.BroadcastReceiver? = null
    internal var releaseDecoderOnBackground: Boolean = false
    internal var pendingBackgroundCrashRecovery: Boolean = false
    internal var backgroundCrashSavedPositionMs: Long = 0L

    internal var skipIntervals: List<SkipInterval> = emptyList()
    internal var chapterSkipIntervals: List<SkipInterval> = emptyList()
    internal var skipDetectionChapters: List<PlayerChapter> = emptyList()
    internal var skipChaptersComputedForDuration: Long = 0L
    internal var skipIntroEnabled: Boolean = true
    internal var chaptersEnabled: Boolean = true
    internal var serverChapters: List<PlayerChapter> = emptyList()
    internal var serverChaptersFetchedKey: String? = null
    internal var chaptersLogKey: String? = null
    internal var mpvChapters: List<PlayerChapter> = emptyList()
    internal var mpvChaptersStreamUrl: String? = null
    internal var parentalGuideEnabled: Boolean = false
    internal var autoSkipSegmentTypes: Set<AutoSkipSegmentType> = emptySet()
    internal var playerSettingsInitialized: Boolean = false
    internal var skipIntroFetchedKey: String? = null
    internal var serverSkipIntervals: List<SkipInterval> = emptyList()
    internal var providerSkipIntervals: List<SkipInterval> = emptyList()
    internal var serverSkipFetchedKey: String? = null
    internal val autoSkippedIntervalKeys: MutableSet<String> = mutableSetOf()
    internal var lastActiveSkipType: String? = null
    internal var autoSubtitleSelected: Boolean = false
    internal var isUserExplicitSubtitleSelection: Boolean = false
    internal var lastSubtitlePreferredLanguage: String? = null
    internal var lastSubtitleSecondaryLanguage: String? = null
    internal var lastSubtitleTertiaryLanguage: String? = null
    internal var lastUseForcedSubtitles: Boolean? = null
    internal var pendingAddonSubtitleLanguage: String? = null
    internal var pendingAddonSubtitleTrackId: String? = null
    internal var pendingAudioSelectionAfterSubtitleRefresh: PendingAudioSelection? = null
    internal var rememberedTrackPreference: TrackPreference? = null
    internal var persistedTrackPreference: TrackPreference? = null
    /** The saved choice as loaded for a content id; restoring trims [persistedTrackPreference] but not this. */
    internal var loadedTrackPreference: Pair<String, TrackPreference>? = null

    /**
     * The lossless audio default runs at most once per stream, and only when
     * no remembered/persisted/carry-over audio preference was seen for it.
     */
    internal var losslessAudioDefaultAppliedForStream: Boolean = false
    internal var persistedAudioPreferenceSeenForStream: Boolean = false
    internal var pendingEngineSwitchTrackPreference: PendingEngineSwitchTrackPreference? = null
    internal var explicitSubtitleSelectionForEngineSwitch: ExplicitSubtitleSelectionForEngineSwitch? = null
    internal var effectiveSubtitleSelectionForEngineSwitch: ExplicitSubtitleSelectionForEngineSwitch? = null
    internal var switchTraceSessionId: Long = 0L
    internal var switchTraceSequence: Long = 0L
    internal var subtitleDisabledByPersistedPreference: Boolean = false
    internal var subtitleAddonRestoredByPersistedPreference: Boolean = false
    internal var pendingRestoredAddonSubtitle: com.nuvio.tv.domain.model.Subtitle? = null
    // An auto-restored addon subtitle whose attach would require a
    // mid-playback media reload is parked here and attached at the next user
    // pause (or superseded by any explicit selection). See
    // autoSelectAddonSubtitleDeferringReload.
    internal var deferredAutoAddonSubtitle: com.nuvio.tv.domain.model.Subtitle? = null
    internal var attachedAddonSubtitleKeys: Set<String> = emptySet()
    internal var hasScannedTextTracksOnce: Boolean = false
    internal var streamReuseLastLinkEnabled: Boolean = false
    internal var autoSwitchInternalPlayerOnErrorEnabled: Boolean = false
    internal var addonSubtitlesEnabled: Boolean = false
    internal var startupEngineFailoverTriggered: Boolean = false
    internal var runtimeInternalPlayerEngineOverride: InternalPlayerEngine? = null
    internal var resolvedAutoPlayerEngine: InternalPlayerEngine? = null
    @Volatile
    internal var currentInternalPlayerEngine: InternalPlayerEngine = InternalPlayerEngine.EXOPLAYER
    internal var streamAutoPlayModeSetting: StreamAutoPlayMode = StreamAutoPlayMode.MANUAL
    internal var streamAutoPlayFallbackActive: Boolean = false
    internal var streamAutoPlayFallbackMaxSources: Int = PlayerSettings.DEFAULT_SOURCE_FALLBACK_MAX_SOURCES
    internal var streamAutoPlayFallbackStartupTimeoutSeconds: Int =
        PlayerSettings.DEFAULT_SOURCE_STARTUP_TIMEOUT_SECONDS
    internal var streamAutoPlayNextEpisodeEnabledSetting: Boolean = false
    internal var streamAutoPlayPreferBingeGroupForNextEpisodeSetting: Boolean = false
    internal var streamAutoPlayTimeoutSecondsSetting: Int = 10
    internal var preloadNextEpisodeSourcesSetting: Boolean = false
    internal var nextEpisodeThresholdModeSetting: NextEpisodeThresholdMode = NextEpisodeThresholdMode.PERCENTAGE
    internal var nextEpisodeThresholdPercentSetting: Float = 98f
    internal var nextEpisodeThresholdMinutesBeforeEndSetting: Float = 2f
    internal var stillWatchingEnabledSetting: Boolean = false
    internal var stillWatchingEpisodeThresholdSetting: Int =
        PlayerSettings.DEFAULT_STILL_WATCHING_EPISODE_THRESHOLD
    internal var mpvHi10pGnextSoftwareFallbackEnabledSetting: Boolean = false
    internal var mpvHardwareDecodeModeSetting: MpvHardwareDecodeMode = MpvHardwareDecodeMode.AUTO_SAFE
    internal var bufferSizeAutomaticSetting: Boolean = true
    internal var mpvDirectDecodeModeSetting: MpvDirectDecodeMode = MpvDirectDecodeMode.AUTOMATIC
    internal var mpvPreferredAudioLanguages: List<String> = emptyList()
    internal var currentStreamBingeGroup: String? = navigationArgs.bingeGroup
    internal var recordedPluginPlayIdentity: String? = null
    // Per-device delay + current stream's behaviorHints.audioDelayMs + the user's tweak on that stream.
    internal var audioDelayParts: AudioDelayParts = AudioDelayParts().withStream(navigationArgs.audioDelayMs ?: 0, navigationArgs.audioDelayLanguage)
    internal var hasAppliedRememberedAudioSelection: Boolean = false
    internal var hasInitializedAudioAmplificationForSession: Boolean = false
    internal var hasInitializedCenterMixForSession: Boolean = false
    internal var nightScheduleJob: Job? = null
    internal var rememberAudioDelayPerDeviceEnabled: Boolean = false
    internal var currentAudioOutputRoute: AudioOutputRoute? = null
    /** PCM or bitstream as last read from the current player's output, and the class whose saved delay is applied. */
    internal var audioDelayFormatReading: AudioDelayClassReading? = null
    internal var audioDelayAppliedClass: AudioDelayFormatClass? = null
    internal var audioDelayClassJob: Job? = null
    /** USB audio has no hardware A/V sync output, so tunneled playback is skipped while it plays. */
    internal var tunnelingBlockedByUsbAudio: Boolean = false
    internal var audioOutputRouteCallback: AudioDeviceCallback? = null
    internal var knownAudioOutputDeviceIds: Set<Int> = emptySet()
    internal var lastBitstreamOutputReading: Pair<PlaybackException, BitstreamOutputReading?>? = null
    internal var tunnelDeadClockSignature: String? = null
    internal var audioRouteChangeJob: Job? = null
    internal var audioRouteChangeFromRoute: AudioOutputRoute? = null
    internal var passthroughReturnCheckJob: Job? = null
    internal var audioReselectPendingFor: ExoPlayer? = null
    internal val passthroughReturnRebuilds: MutableMap<String, Int> = mutableMapOf()
    internal var busyOutputCheckJob: Job? = null
    internal var busyOutputCheckStreamUrl: String? = null
    internal val busyOutputReturnRebuilds: MutableMap<String, Int> = mutableMapOf()

    internal var lastBufferLogTimeMs: Long = 0L
    internal var pendingSeekFlush: Boolean = false
    internal var suppressBufferingUiForSeek: Boolean = false
    internal var seekBufferingUiJob: Job? = null
    internal var seekBufferingUiDeferred: Boolean = false
    internal val seekBufferingUiDelayMs = 1000L

    internal var lastVodTelemetryRefreshTimeMs: Long = 0L
    internal var cachedVodCacheLogState: String = "vod=warming"
    internal var bufferLogsEnabled: Boolean = false
    internal var lastProgressUiUpdateUptimeMs: Long = 0L
    internal var lastSkipIntervalEvaluationUptimeMs: Long = 0L
    internal var lastNextEpisodeEvaluationUptimeMs: Long = 0L
    internal var bufferLogJob: Job? = null
    internal val gainAudioProcessor = GainAudioProcessor().also { processor ->
        processor.onPcmChannelCountChanged = {
            scope.launch(Dispatchers.Main) { updateAudioControlAvailability() }
        }
    }
    internal var loudnessEnhancer: LoudnessEnhancer? = null
    internal var trackSelector: DefaultTrackSelector? = null
    internal var currentMediaSession: MediaSession? = null
    internal var mpvMediaSessionPlayer: MpvMediaSessionPlayer? = null
    internal var ffmpegAudioRenderer: FfmpegAudioRenderer? = null
    internal var mpvView: NuvioMpvSurfaceView? = null
    internal val subtitleCueTracker = SubtitleCueTracker()
    internal var mpvInitializationInProgress: Boolean = false
    internal var mpvMediaLoadPrepared: Boolean = false
    internal var lastMpvOutputChannels: Int = -1
    internal var mpvTrackRefreshJob: Job? = null
    internal var mpvTrackRefreshInProgress: Boolean = false
    internal val mpvTrackRefreshGate = MpvTrackRefreshGate()
    internal val mpvChapterRefreshGate = MpvTrackRefreshGate()
    internal val autoSubtitleEvalGate = AutoSubtitleEvalGate()
    internal var pendingMpvHardRestartOnNextAttach: Boolean = false
    internal var mpvEventRelay: MpvEventRelay? = null
    internal var mpvEventRelayEpoch: Long = 0
    internal var mpvSurfaceWaitTicks: Int = 0
    internal var mpvIdleActiveTicks: Int = 0
    internal var mpvStartupStallTicks: Int = 0
    internal var mpvStartupAbsoluteTicks: Int = 0
    internal var mpvStartupCacheGrowthTicks: Int = 0
    internal var mpvLastDemuxerCacheSec: Double = 0.0
    internal var mpvActivePlaylistEntryId: Long? = null
    internal var mpvLastFileError: String? = null
    internal var mpvErrorRecoveryArmed: Boolean = false
    internal var mpvFallbackUserAgentRetried: Boolean = false
    internal var mpvLastRequestedStartPositionMs: Long = 0L
    internal var mpvLastRequestedStartUrl: String? = null
    internal var mpvLastRequestedStartPercent: Float? = null
    internal var mpvStableProgressResetJob: Job? = null
    @Volatile internal var mpvLastErrorLogLine: String? = null
    internal var mpvLastHttpErrorAtMs: Long = 0L
    internal var mpvRefusals = MpvRefusals()
    internal val mpvErrorHandlingInProgress = AtomicBoolean(false)
    internal var delayMpvResumeSeekUntilVideoTrack: Boolean = false
    internal var mpvDelayStartAfterAfrSwitch: Boolean = false
    /** The mode rate frame rate matching applied for this film before MPV started; 0 when it applied none. */
    internal var mpvAfrDisplayHz: Float = 0f
    internal var mpvAfrMemory: MpvAfrMemory? = null
    internal val mpvFrameTimingLog = MpvFrameTimingLog()
    internal val mpvDropMeter = MpvDropMeter()
    // Exo counterpart of the MPV settle hold: set when the AFR preflight
    // actually changed the display mode, consumed by initializePlayer to hold
    // playback start briefly so the (tunneled) pipeline does not begin inside
    // the mode transition.
    internal var exoDelayStartAfterAfrSwitch: Boolean = false
    // True while playback waits for the TV to settle after a pre-start mode switch; every start site stands
    // down and the settle job starts playback when it ends.
    internal var afrSettleHolding: Boolean = false
    internal var afrSettleJob: Job? = null
    internal var filmRunJob: Job? = null
    internal var afrSettleToken: Int = 0
    // Frame rate taken from ExoPlayer's reported track format between prepare
    // and first frame, instead of a MediaExtractor probe on the ExoPlayer engine
    // path. trackAfrAttemptedForCurrentStream gates one attempt
    // per stream; afrTrackSwitchInFlight holds playback start while a track-driven
    // display-mode switch settles; afrModeAppliedPreStart records that the
    // cache-hit preflight already applied a mode so the track path stands down.
    internal var trackAfrAttemptedForCurrentStream: Boolean = false
    @Volatile internal var afrTrackSwitchInFlight: Boolean = false
    // Per-stream generation stamp for the track-AFR coroutine. An old
    // stream's coroutine reaching its finally block must not collapse the new
    // stream's start-hold; incremented at every per-stream AFR reset.
    @Volatile internal var afrTrackGeneration: Int = 0
    internal val afrPreflightGate = AfrPreflightGate()
    internal var afrModeAppliedPreStart: Boolean = false
    // The raw fps of a provisional seed applied by the cache preflight from
    // prewarm head bytes, or 0f. The track-format path validates the real
    // reported rate against this and corrects on mismatch. Reset per stream.
    internal var afrSeededRateRaw: Float = 0f
    internal var afrSeededInterlaced: Boolean = false
    // The film's header started this film's switch.
    internal var headerRateRaw: Float = 0f
    // The rate known before the film was opened, until the film itself has confirmed or corrected it.
    internal var knownRate: com.nuvio.tv.core.player.FrameRateUtils.FrameRateDetection? = null
    internal var knownFrom: KnownFrom = KnownFrom.SAVED
    internal var rateKeptForNextEpisode: Boolean = false
    internal val rateCorrection = kotlinx.coroutines.flow.MutableStateFlow<RateCorrection?>(null)
    // The display mode changed before the film's tracks were out, so an HDR film may have to stand on its first picture.
    internal var switchedEarly: Boolean = false
    // Sound is off for a display mode switch; the player keeps that across a source change.
    internal var afrAudioQuiesced: Boolean = false
    // True while an HDR film stands on its first picture, see holdFilmForHdrPicture.
    internal var hdrPictureHolding: Boolean = false
    internal var hdrPictureHoldJob: Job? = null
    internal var firstPictureAtMs: Long = 0L
    // Hard cap on total automatic recoveries per stream URL, across
    // all fallback ladders, so a persistently failing pipeline (e.g. wedged
    // hardware decoder) surfaces an error in bounded time instead of silently
    // re-preparing for minutes.
    internal var autoRecoveryBudgetUrl: String = ""
    internal var autoRecoveryCountForCurrentStream: Int = 0
    internal var pauseOverlayJob: Job? = null
    internal val pauseDetails = PauseDetailsRequest()
    internal val pauseOverlayDelayMs = 5000L
    internal val seekProgressSyncDebounceMs = 700L
    internal val audioDelayUs = AtomicLong(0L)
    internal val subtitleDelayUs = AtomicLong(0L)
    // Offset for embedded subtitles from the stream's audio source; never persisted.
    internal val streamSubtitleDelayUs = AtomicLong(0L)
    internal var pendingPreviewSeekPosition: Long?
        get() = _uiState.value.pendingPreviewSeekPosition
        set(value) {
            _uiState.update { state ->
                if (state.pendingPreviewSeekPosition == value) {
                    state
                } else {
                    state.copy(pendingPreviewSeekPosition = value)
                }
            }
        }
    // Auto-expires an uncommitted preview. The ACTION_UP commit is swallowed when
    // a panel (Still Watching / end-of-episode) opens mid-gesture; without expiry
    // the timeline stays pinned to the phantom position and the next gesture
    // commits from it, possibly across an episode boundary.
    internal var pendingPreviewSeekExpiryJob: kotlinx.coroutines.Job? = null
    internal var pendingResumeProgress: WatchProgress? = null
    internal val autoSyncOverrides = mutableMapOf<String, AutoSyncOverride>()
    internal var hasRetriedCurrentStreamAfter416: Boolean = false
    internal var isReleasingPlayer: Boolean = false
    internal var cachedDecoderPriority: Int = 1
    internal var hasTriedAudioPcmFallback: Boolean = false
    internal var pendingAudioPcmFallbackRebuild: Boolean = false
    // Same-configuration rebuilds after a bitstream (passthrough) AudioTrack refusal, per stream.
    internal val playbackRecoveryGate = PlaybackRecoveryGate()
    internal val sinkErrorLimiter = com.nuvio.tv.core.report.SinkErrorLimiter()
    internal val audioSinkStuckDetector = AudioSinkStuckDetector()
    internal var playbackRecoveryJob: Job? = null
    internal var networkDropWatchJob: Job? = null
    internal var networkDropRecoveredId: Int = 0
    internal val liveWindowRecovery = LiveWindowRecovery()
    internal var hasTriedDv7HevcFallback: Boolean = false
    internal var forceDv7ToHevc: Boolean = false
    internal var startupRetryCount: Int = 0
    internal var parsingErrorProbeAttempted: Boolean = false
    /** A Blu-ray found behind the current stream after it failed to parse. */
    internal var currentStreamBluray: BlurayPlaylistResolver.RemoteLayout? = null
    internal var clipPlaylistProbedUrl: String? = null
    /** The disc's titles by playlist name, from the clip probe. */
    internal var discTitlePlaylists: Map<String, BlurayPlaylistResolver.RemoteLayout.Playlist> = emptyMap()
    internal var discFeatureTitle: String? = null
    /** Where the feature was left for another title of its disc. */
    internal var discFeaturePositionMs: Long = 0L
    internal var discTitleLanguagesJob: Job? = null
    internal var hasRetriedCurrentStreamAfterUnexpectedNpe: Boolean = false
    internal var hasRetriedCurrentStreamAfterMediaPeriodHolderCrash: Boolean = false
    internal var timeoutRecoveryAttempts: Int = 0
    internal var errorRetryCount: Int = 0
    internal var consecutiveAutoPlayCount: Int = 0
    internal var errorRetryJob: Job? = null
    internal var stableProgressResetJob: Job? = null
    @Volatile internal var currentPlayerSettingsForReport: PlayerSettings = PlayerSettings()
    @Volatile internal var hasObservedPlayerSettings: Boolean = false

    internal val dv7ToHevcForcedStreamUrls: MutableSet<String> = mutableSetOf()
    // AM9 native FEL: streams that left the native dual-layer path (MEL, non-P7 RPU, device error or
    // stall) and are re-prepared on the AUTO path.
    internal val nativeFelDisabledStreamUrls: MutableSet<String> = mutableSetOf()
    internal var isNativeFelActiveForCurrentPlayback: Boolean = false
    // Streams where manual Convert-to-DV8.1 mode 2 failed to play, so the next
    // attempt is forced to libdovi mode 1 before falling back to HDR10 base layer.
    internal val dv7Mode1ForcedStreamUrls: MutableSet<String> = mutableSetOf()
    // Streams that hit a 4001 on a policy-denied audio format and must be
    // rebuilt with the FFmpeg audio renderer preferred (audio-local reorder).
    internal val preferFfmpegAudioStreamUrls: MutableSet<String> = mutableSetOf()
    internal val tunnelingDisabledStreamUrls: MutableSet<String> = mutableSetOf()
    internal var tunnelStallStrike: PlayerTunnelAvSyncPolicy.StallStrike? = null
    internal var surroundResolveInputs: SurroundResolveInputs? = null
    internal var lastAppliedSurroundResolve: SurroundResolveResult? = null
    internal var lastAppliedSurroundHdmi: AudioChainProbe.HdmiPlugSnapshot? = null
    // Policy the current player was built with; lets error recovery test denial
    // without re-deriving settings.
    internal var currentAudioPassthroughPolicy: com.nuvio.tv.core.player.AudioPassthroughPolicy? = null
    internal val vc1TrackSelectionBypassStreamUrls: MutableSet<String> = mutableSetOf()
    internal val vc1DecoderRetryStreamUrls: MutableSet<String> = mutableSetOf()
    internal val mpvFormatFallbackStreamUrls: MutableSet<String> = mutableSetOf()
    internal val readerCrashRetryStreamUrls: MutableSet<String> = mutableSetOf()
    /** Streams MPV must decode in software: the box's hardware decoder can't take them. */
    internal val mpvSoftwareDecodeStreamUrls: MutableSet<String> = mutableSetOf()
    /** What ExoPlayer read of the last of those streams; the track fields are cleared when MPV starts. */
    internal var mpvSoftwareDecodeFormat: androidx.media3.common.Format? = null
    internal val mpvDecodedSoundStreamUrls: MutableSet<String> = mutableSetOf()
    internal val mpvNoProgressCheck = MpvNoProgressCheck()
    internal val safeAudioForcedStreamUrls: MutableSet<String> = mutableSetOf()
    // Own IEC output failures per stream; from the second one, rebuilds leave HD audio to the system sink.
    internal val iecFailureStrikes: MutableMap<String, Int> = mutableMapOf()
    internal val iecOffStreamUrls: MutableSet<String> = mutableSetOf()
    internal val iecLastFailureMs: MutableMap<String, Long> = mutableMapOf()
    internal val iecDecodeStreamUrls: MutableSet<String> = mutableSetOf()
    internal val pcmFallbackStreamUrls: MutableSet<String> = mutableSetOf()
    internal var iecFailureReturnJob: Job? = null
    internal var playerNoticeJob: Job? = null
    internal val audioDisabledForcedStreamUrls: MutableSet<String> = mutableSetOf()
    internal val audioPlayedStreamUrls: MutableSet<String> = mutableSetOf()
    internal val positionStallRecovery = PositionStallRecovery()
    internal var positionStallSelfSeek: Boolean = false
    internal val soundReturnTriedStreamUrls: MutableSet<String> = mutableSetOf()
    internal var soundReturnJob: Job? = null
    // URLs proven dead this session (sniff failure on a non-media body, or HTTP
    // 404/410): auto-failover skips them and the source panel greys them out.
    internal val deadSourceStreamUrls: MutableSet<String> = mutableSetOf()
    internal var deadSourceFailoverCount: Int = 0

    /** The link whose search for another source ended with only files of another title, see [noteOtherTitlesLeft]. */
    internal var otherTitlesLeftUrl: String? = null
    internal var heldFailoverCard: HeldFailoverCard? = null
    /** Certificates the viewer said no to since the player was opened. */
    internal val declinedCertificates: MutableSet<Pair<String, String>> = mutableSetOf()
    internal var certificateRefusedFirst: CertificateRefusedSource? = null
    internal var certificateAsked: CertificateRefusedSource? = null
    internal var certificateAnswerJob: Job? = null
    internal val allowedServerUrls: MutableSet<String> = mutableSetOf()
    internal var mpvCertificateLookedAtUrl: String? = null
    internal val torrentSwarm = SwarmWindow()
    /** A saved link that failed has had its source asked for a fresh link once. */
    internal var freshLinkForReusedLinkTried: Boolean = false
    /** The link whose small first answer was asked again once before the notice card. */
    internal var noticeReaskedUrl: String? = null
    internal var noticeReaskJob: kotlinx.coroutines.Job? = null
    /** Media server versions already asked again after a 404/410 since this play started. */
    internal val serverDeadAnswerRetried = mutableSetOf<String>()
    internal var serverReopenTriedUrl: String? = null
    internal var hasRetriedAfterMimeOverrideClear: Boolean = false
    internal var isMapDv7ToHevcActiveForCurrentPlayback: Boolean = false
    internal var isManualDv81Mode2ActiveForCurrentPlayback: Boolean = false
    internal var isExperimentalDv7ToDv81ActiveForCurrentPlayback: Boolean = false
    internal var isVc1TrackSelectionBypassActiveForCurrentPlayback: Boolean = false
    internal var isSafeAudioModeActiveForCurrentPlayback: Boolean = false
    internal var isTunnelingActiveForCurrentPlayback: Boolean = false
    internal var isAudioDisabledForCurrentPlayback: Boolean = false
    internal var hasAttemptedDv7ToDv81ForCurrentPlayback: Boolean = false
    internal var dv7ToDv81BridgeVersionForCurrentPlayback: String? = null
    internal var dv7ToDv81LastProbeReasonForCurrentPlayback: String? = null

    internal var playerInitializationStartedAtMs: Long = 0L
    internal var pendingSeekTelemetryRequestedAtMs: Long = 0L
    internal var pendingSeekTelemetryTargetMs: Long = -1L
    internal var pendingSeekTelemetryReadyAtMs: Long = 0L
    internal var pendingSeekTelemetryReadyLatencyMs: Long = -1L
    internal var pendingSeekTelemetryAwaitingFirstFrame: Boolean = false
    internal var pendingSeekTelemetryReadyAssumed: Boolean = false

    internal var currentScrobbleItem: TrackingMediaReference? = null
    internal var activeAddonPlayerEventTarget: AddonPlayerEventTarget? = null
    internal var lastAddonPlayerAction: AddonPlayerAction? = null
    internal var currentTraktEpisodeMapping: EpisodeMappingEntry? = null
    internal var currentTraktEpisodeMappingKey: String? = null
    internal var hasSentScrobbleStartForCurrentItem: Boolean = false
    internal var hasRequestedScrobbleStartForCurrentItem: Boolean = false
    internal var hasPausedScrobbleForCurrentItem: Boolean = false

    /** A start was sent for this item while the playback was already past the completion bar. */
    internal var hasSentStartAboveCompletionBarForCurrentItem: Boolean = false
    internal var scrobbleStartRequestGeneration: Long = 0L
    internal var playbackPreparationJob: Job? = null
    internal var traktMappingJob: Job? = null
    // Saved-progress read launched at
    // preparePlaybackBeforeStart, joined in initializePlayer before
    // either engine reads the resume position.
    internal var savedProgressDeferred: kotlinx.coroutines.Deferred<Unit>? = null
    internal var hasSentCompletionScrobbleForCurrentItem: Boolean = false

    /** Tracking services the media server already sends this play to, worked out when the play starts. */
    @Volatile
    internal var serverScrobbledProviders: Set<TrackingProviderId> = emptySet()

    /** A start was sent below the bar for this item, so the account owns its playback. */
    internal var hasOpenedScrobbleSessionForCurrentItem: Boolean = false

    /** Where the last start of this playback began, for a stop that ends above the bar. */
    internal var scrobbleStartProgressPercent: Double? = null

    /** Identifies this run of the player, so trackers collapse a completion they already wrote. */
    internal var scrobblePlaybackId: Long = 0L

    internal var requestedUseLibassByUser: Boolean = false
    internal var libassPipelineOverrideForCurrentStream: Boolean? = null
    internal var activePlayerUsesLibass: Boolean = false
    internal var activeAssVideoEffect: com.nuvio.tv.libass.media.effect.AssVideoEffectAsync? = null
    internal var libassPipelineSwitchInFlight: Boolean = false
    internal var hasDetectedAssSsaTrackForCurrentStream: Boolean = false
    internal var hasDetectedDolbyVisionForCurrentStream: Boolean = false
    internal var requestedLibassRenderMode: com.nuvio.tv.data.local.LibassRenderMode =
        com.nuvio.tv.data.local.LibassRenderMode.OVERLAY
    internal var libassPipelineDecisionStreamUrl: String? = null
    internal var torrentStreamJob: Job? = null
    internal var torrentStateObserverJob: Job? = null
    internal var torrentMetadataWatchJob: Job? = null
    internal var torrentErrorRecoveryTarget: TorrentRetryTarget? = null
    internal var torrentRecoveredBeforeFirstFrame = false
    internal val torrentRecoveryStartGuard = TorrentRecoveryStartGuard()
    internal var lastTorrentRetryTarget: TorrentRetryTarget? = null
    internal var isTorrentStream: Boolean = navigationArgs.infoHash != null && !initialStreamUrl.startsWith("http")
    internal var currentInfoHash: String? = navigationArgs.infoHash
    internal var currentFileIdx: Int? = navigationArgs.fileIdx
    internal var currentTorrentSources: List<String>? =
        navigationArgs.sourcesJson?.let { raw ->
            runCatching {
                val arr = org.json.JSONArray(raw)
                (0 until arr.length()).mapNotNull { i ->
                    arr.optString(i).takeIf { s -> s.isNotEmpty() }
                }
            }.getOrNull()?.takeIf { it.isNotEmpty() }
        }

    internal var currentStreamHasVideoTrack: Boolean = false
    internal var currentVideoTrackIsLikelyVc1: Boolean = false
    internal var currentVideoTrackMimeType: String? = null
    internal var currentVideoTrackCodecs: String? = null
    // Negotiated audio output path, from onAudioTrackInitialized.
    // e.g. "TrueHD -> Passthrough (TrueHD, 48 kHz, 8ch)" / "DTS-HD -> PCM decode".
    internal var currentAudioPathDescription: String? = null
    internal var currentAudioPathFromIec: Boolean = false
    // A PCM row kept back while the IEC output was about to open, written if IEC never comes.
    internal var heldAudioPathJob: kotlinx.coroutines.Job? = null
    // Leaving the player screen: the tracker calls run off the screen thread.
    internal var dispatchScrobblesOffMain: Boolean = false
    // True while the negotiated AudioTrack encoding is
    // non-PCM (bitstream bypass). Gain and skip-silence are PCM processors, so
    // they are silent no-ops in this state; the UI gates on this instead of
    // offering a dead slider. Set from onAudioTrackInitialized (Exo only -
    // MPV always decodes), reset per playback and on release.
    internal var isAudioOutputBypassing: Boolean = false
    // The audio session the system sound-effects control was last told is open, until it is told it closed.
    internal var effectControlSessionId: Int? = null
    internal var currentVideoTrackWidth: Int = 0
    internal var currentVideoTrackHeight: Int = 0
    internal var currentVideoTrackBitrate: Int = -1
    internal var currentVideoTrackColorTransfer: Int? = null
    internal var currentVideoTrackSelected: Boolean = false
    internal var currentVideoTrackBestSupport: Int = C.FORMAT_UNSUPPORTED_TYPE
    internal var lastLoggedVideoTrackSignature: String? = null

    internal var episodeStreamsJob: Job? = null
    internal var episodeStreamsCacheRequestKey: String? = null
    internal val streamCacheKey: String?
        get() {
            val type = contentType?.lowercase()
            val vid = currentVideoId
            return if (type.isNullOrBlank() || vid.isNullOrBlank()) null else "$type|$vid"
        }

    init {
        // NOTE: Saved watch progress is loaded inside preparePlaybackBeforeStart()
        // via loadSavedProgressSuspend() — NOT here.  Loading it in the init block
        // was a fire-and-forget coroutine that raced against initializePlayer(),
        // causing the resume seek to be silently lost when ExoPlayer's STATE_READY
        // fired before the DB read completed.
        observeSubtitleSettings()
        if (contentType.equals("cloud", ignoreCase = true)) {
            initializeCloudPlaybackSequence()
        } else {
            fetchMetaDetails(contentId, contentType)
        }
        observeBlurUnwatchedEpisodes()
        observeEpisodeOptionsOverlayStyle()
        observeEpisodeWatchProgress()
        observeTorrentSettings()
        observeStreamBadgeSettings()
        observeDeviceLocalAspectMode()
        // Fork: observePlayerStatsHud() deliberately not armed, upstream stats HUD stays permanently dormant.
        observeDeviceLocalTransparentLetterbox()
        observeDeviceLocalTunneledSurfaceFill()
        observeDeviceLocalReleaseDecoderOnBackground()
        observeStreamDelayTrackSelection()
    }

    // The stream delay hint can be scoped to a language: re-apply it whenever the selected tracks change.
    private fun observeStreamDelayTrackSelection() {
        scope.launch {
            _uiState
                .map { state ->
                    val audio = state.audioTracks.getOrNull(state.selectedAudioTrackIndex)
                    val subtitle = state.subtitleTracks.getOrNull(state.selectedSubtitleTrackIndex)
                    listOf(
                        audio != null, audio?.language,
                        subtitle != null, subtitle?.language,
                        state.selectedAddonSubtitle != null
                    )
                }
                .distinctUntilChanged()
                .collect { syncStreamDelayWithSelectedTracks() }
        }
    }

    private fun observeTorrentSettings() {
        scope.launch {
            torrentSettings.settings.collect { settings ->
                _uiState.update { it.copy(hideTorrentStats = settings.hideTorrentStats) }
            }
        }
    }

    private fun observeStreamBadgeSettings() {
        scope.launch {
            streamBadgeSettingsDataStore.settings.collect { settings ->
                val filters = if (settings.showInPlayer) {
                    withContext(Dispatchers.Default) {
                        StreamBadgeMatcher.compileCached(settings.rules.forPlayer(settings.playerBadgeSource))
                    }
                } else {
                    emptyList()
                }
                _uiState.update {
                    it.copy(
                        showFileSizeBadges = settings.showFileSizeBadges,
                        showAddonLogo = settings.showAddonLogo,
                        streamBadgePlacement = settings.badgePlacement,
                        hasStreamBadgeRules = settings.rules.hasImport,
                        showPlayerBadges = settings.showInPlayer,
                        playerBadgeFilters = filters
                    )
                }
            }
        }
    }

    fun onCleared() {
        leaveWatchElsewhere()
        saveAiTranslationOnExit()
        releaseSpeechSubtitles()
        StartSteps.cancel(launchStartedAtElapsedMs)
        com.nuvio.tv.core.image.PictureMemoryRelease.cancelDuringFilm()
        scrubGlideJob?.cancel()
        seekSettleJob?.cancel()
        ScrubGlide.stop()
        playerSession.close()
        stopServerPlayback()
        cancelStreamFallback()
        com.nuvio.tv.core.usenet.UsenetSidecar.peek()?.release(currentStreamUrl)
        releasePlayer(flushPlaybackState = true, trimBufferInBackground = true)
        PlaybackByteCounter.firstLengthListener = null
        stopTorrentStream()
        torrentService.shutdown()
        startupLoadingReportJob?.cancel()
        vodTelemetryJob?.cancel()
        mediaSourceFactory.shutdown()
        sourceChipErrorDismissJob?.cancel()
        com.nuvio.tv.core.player.PlayerTeardownThread.cancel(
            listOfNotNull(sourceStreamsScope?.coroutineContext?.get(Job), episodeStreamsScope?.coroutineContext?.get(Job))
        )
        sourceStreamsScope = null
        episodeStreamsScope = null
    }

}

internal fun PlayerRuntimeController.beginSwitchTraceSession(
    reason: String,
    targetEngine: InternalPlayerEngine?
) {
    switchTraceSessionId = System.currentTimeMillis()
    switchTraceSequence = 0L
    logSwitchTrace(
        stage = "session-begin",
        message = "reason=$reason sourceEngine=$currentInternalPlayerEngine targetEngine=$targetEngine"
    )
}

internal fun PlayerRuntimeController.logSwitchTrace(
    stage: String,
    message: String
) {
    if (!PlayerRuntimeController.SWITCH_TRACE_ENABLED) return
    if (switchTraceSessionId == 0L) {
        switchTraceSessionId = System.currentTimeMillis()
        switchTraceSequence = 0L
    }
    val sequence = ++switchTraceSequence
    val streamToken = currentStreamUrl.hashCode().toUInt().toString(16)
    Log.w(
        PlayerRuntimeController.SWITCH_TRACE_TAG,
        "sid=$switchTraceSessionId seq=$sequence stage=$stage engine=$currentInternalPlayerEngine streamToken=$streamToken $message"
    )
}
