package com.nuvio.tv.data.repository

import android.os.SystemClock
import com.nuvio.tv.core.tracking.TrackingMediaReference
import android.util.Log
import com.nuvio.tv.core.tracking.movieCompletionIndex
import androidx.annotation.VisibleForTesting
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.data.remote.api.TraktApi
import com.nuvio.tv.data.remote.dto.trakt.TraktEpisodeDto
import com.nuvio.tv.data.remote.dto.trakt.TraktHistoryEpisodeAddDto
import com.nuvio.tv.data.remote.dto.trakt.TraktHistoryAddRequestDto
import com.nuvio.tv.data.remote.dto.trakt.TraktHistoryAddResponseDto
import com.nuvio.tv.data.remote.dto.trakt.TraktHistorySeasonAddDto
import com.nuvio.tv.data.remote.dto.trakt.TraktHistoryShowAddDto
import com.nuvio.tv.data.remote.dto.trakt.TraktHistoryMovieAddDto
import com.nuvio.tv.data.remote.dto.trakt.TraktHistoryEpisodeRemoveDto
import com.nuvio.tv.data.remote.dto.trakt.TraktHistoryRemoveRequestDto
import com.nuvio.tv.data.remote.dto.trakt.TraktHistorySeasonRemoveDto
import com.nuvio.tv.data.remote.dto.trakt.TraktHistoryShowRemoveDto
import com.nuvio.tv.data.remote.dto.trakt.TraktMovieDto
import com.nuvio.tv.data.remote.dto.trakt.TraktIdsDto
import com.nuvio.tv.data.remote.dto.trakt.TraktPlaybackItemDto
import com.nuvio.tv.data.remote.dto.trakt.TraktUserEpisodeHistoryItemDto
import com.nuvio.tv.data.remote.dto.trakt.TraktWatchedMovieItemDto
import com.nuvio.tv.data.remote.dto.trakt.TraktWatchedShowItemDto
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.repository.MetaRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import retrofit2.Response
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import javax.inject.Inject
import javax.inject.Singleton

/** Fully watched shows bypass add-on numbering in mapEpisodeHistoryItem. */
internal fun traktHistoryMappingPrefetchIds(contentIds: List<String>, fullyWatched: Set<String>): List<String> =
    contentIds.filter { it.isNotBlank() && it !in fullyWatched }.distinct()

internal fun traktRefreshEvents(signals: Flow<Unit>): Flow<Unit> = signals.onStart { emit(Unit) }

@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class TraktProgressService @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
    private val traktApi: TraktApi,
    private val traktAuthService: TraktAuthService,
    @com.nuvio.tv.core.di.ProviderMetadata private val metaRepository: MetaRepository,
    private val tmdbService: com.nuvio.tv.core.tmdb.TmdbService,
    private val traktSettingsDataStore: TraktSettingsDataStore,
    private val layoutPreferenceDataStore: com.nuvio.tv.data.local.LayoutPreferenceDataStore,
    private val traktEpisodeMappingService: TraktEpisodeMappingService,
    private val profileManager: ProfileManager,
    private val watchedSeriesStateHolder: com.nuvio.tv.data.local.WatchedSeriesStateHolder
) {
    companion object {
        private const val TAG = "TraktProgressSvc"
        private const val WATCHED_PAGE_LIMIT = 250
        private const val WATCHED_MAX_PAGES = 1_000
        private const val WATCHED_SHOWS_EXTENDED = "progress"
        private val MAPPING_CONCURRENCY =
            maxOf(2, minOf(Runtime.getRuntime().availableProcessors() * 2, 16))
    }

    private fun trace(message: String) {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, message)
        }
    }

    data class TraktCachedStats(
        val moviesWatched: Int = 0,
        val showsWatched: Int = 0,
        val episodesWatched: Int = 0,
        val totalWatchedHours: Int = 0
    )

    private data class TimedCache<T>(
        val value: T,
        val updatedAtMs: Long
    )

    /** Tracker coordinates own completion timestamps. Detail fetches supply only catalogue
     * mapping and playback positions for the two projections of that same history. */
    private data class ShowHistory(
        val contentId: String,
        val name: String = contentId,
        val traktId: Int? = null,
        val aliases: Set<String> = setOf(contentId),
        val watched: Map<Pair<Int, Int>, Long> = emptyMap(),
        val details: EpisodeDetails? = null,
        val repeatDates: Map<Pair<Int, Int>, Long> = emptyMap()
    ) {
        fun completion(key: Pair<Int, Int>, at: Long) = WatchProgress(
            contentId, "series", name, null, null, null, "$contentId:${key.first}:${key.second}",
            key.first, key.second, null, 1, 1, at, progressPercent = 100f,
            source = WatchProgress.SOURCE_TRAKT_SHOW_PROGRESS, traktShowId = traktId,
            traktHistoryEpisode = com.nuvio.tv.domain.model.EpisodeCoordinates(key.first, key.second),
            confirmedProviderReplay = at > 0 && repeatDates[key] == at
        )

        fun seed(furthest: Boolean): WatchProgress? {
            val episodes = watched.entries.filter { it.key.first > 0 && it.key.second > 0 }
            val order = compareBy<Map.Entry<Pair<Int, Int>, Long>>({ it.key.first }, { it.key.second })
            val latest = episodes.maxWithOrNull(compareBy<Map.Entry<Pair<Int, Int>, Long>> { it.value }.then(order)) ?: return null
            val latestIsReplay = latest.value > 0 && repeatDates[latest.key] == latest.value
            val selected = if (furthest && !latestIsReplay) episodes.maxWith(order) else latest
            return completion(selected.key, selected.value).copy(latestSeriesActivity = episodes.maxOf { it.value })
        }

        fun progress(native: Boolean): Map<Pair<Int, Int>, WatchProgress> = buildMap {
            watched.forEach { (key, at) ->
                val episode = completion(key, at)
                val mapping = if (native) null else details?.addon?.get(key)
                if (mapping == null) put(key, episode)
                else put(mapping.season to mapping.episode, episode.copy(season = mapping.season,
                    episode = mapping.episode, videoId = "$contentId:${mapping.season}:${mapping.episode}",
                    episodeTitle = mapping.title))
            }
            details?.playback.orEmpty().forEach { (raw, mapped) ->
                val episode = if (native) raw else mapped
                val key = episode.season!! to episode.episode!!
                if (episode.lastWatched > (get(key)?.lastWatched ?: Long.MIN_VALUE)) put(key, episode)
            }
        }
    }

    private data class EpisodeDetails(
        val airedEpisodes: List<Pair<Int, Int>>,
        val addon: Map<Pair<Int, Int>, EpisodeMappingEntry>,
        val playback: List<Pair<WatchProgress, WatchProgress>>,
        val updatedAtMs: Long,
        val activityVersion: Long,
        val hasCompletedSnapshot: Boolean
    )

    private data class EpisodeProgressFetchResult(
        val watched: Map<Pair<Int, Int>, Long>?,
        val details: EpisodeDetails
    )

    private data class EpisodeHistoryAddAttempt(
        val response: Response<TraktHistoryAddResponseDto>,
        val remappedEpisode: EpisodeMappingEntry? = null
    )

    private data class OptimisticProgressEntry(
        val progress: WatchProgress,
        val expiresAtMs: Long
    )

    private data class EpisodeMetadata(
        val title: String?,
        val thumbnail: String?,
        val runtimeMs: Long = 0L
    )

    private data class ContentMetadata(
        val name: String?,
        val poster: String?,
        val backdrop: String?,
        val logo: String?,
        val episodes: Map<Pair<Int, Int>, EpisodeMetadata>,
        val runtimeMs: Long = 0L
    )

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Uncaught exception in TraktProgressService scope", throwable)
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val refreshSignals = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val remoteProgress = MutableStateFlow<List<WatchProgress>>(emptyList())
    private val optimisticProgress = MutableStateFlow<Map<String, OptimisticProgressEntry>>(emptyMap())
    private val metadataState = MutableStateFlow<Map<String, ContentMetadata>>(emptyMap())
    private data class MovieHistory(val profileId: Int? = null, val byId: Map<String, Long?> = emptyMap())
    private val watchedMoviesState = MutableStateFlow(MovieHistory())

    fun movieCompletionTimes(profileId: Int): Flow<Map<String, Long?>> = watchedMoviesState.map {
        if (it.profileId == profileId) it.byId else emptyMap()
    }
    private val histories = MutableStateFlow<Map<String, ShowHistory>>(emptyMap())
    fun hasWatchedNativeEpisode(profileId: Int, showId: Long?, season: Int?, episode: Int): Boolean =
        profileId == profileManager.activeProfileId.value && confirmedHistoryProfile == profileId && season != null &&
            showId != null && histories.value.history("trakt:$showId")?.watched?.containsKey(season to episode) == true
    private data class PlaybackWindow(val profile: Int, val since: Long, val until: Long, val sessions: Set<Long>)
    private data class NativeEpisodePlayback(val profile: Int, val rows: List<TraktPlaybackItemDto>)
    private val nativeEpisodePlayback = MutableStateFlow<NativeEpisodePlayback?>(null)
    private val canonicalPlaybackMutex = Mutex()
    @Volatile private var confirmedPlayback: PlaybackWindow? = null
    private val confirmedHistory = MutableStateFlow<Int?>(null)
    private var confirmedHistoryProfile: Int?
        get() = confirmedHistory.value
        set(value) { confirmedHistory.value = value }

    fun confirmsRemovedWatch(profileId: Int, event: WatchProgress): Boolean {
        if (profileManager.activeProfileId.value != profileId || event.lastWatched <= 0) return false
        if (event.source == WatchProgress.SOURCE_TRAKT_PLAYBACK) {
            val window = confirmedPlayback ?: return false
            return window.profile == profileId && event.lastWatched in window.since..window.until &&
                event.traktPlaybackId != null && event.traktPlaybackId !in window.sessions
        }
        if (confirmedHistoryProfile != profileId || event.source !in setOf(WatchProgress.SOURCE_TRAKT_HISTORY,
                WatchProgress.SOURCE_TRAKT_SHOW_PROGRESS) || event.lastWatched > watchedShowSeedsUpdatedAtMs) return false
        val episode = event.traktHistoryEpisode ?: return false
        val parent = event.traktShowId ?: return false
        val show = histories.value.history("trakt:$parent") ?: return false
        if (show.traktId != parent) return false
        return (show.watched[episode.season to episode.episode] ?: 0L) < event.lastWatched
    }
    /** Content IDs of shows dropped on Trakt (from users/hidden/progress_watched). */
    private val hiddenProgressShowIds = MutableStateFlow<Set<String>>(emptySet())
    private var hiddenProgressShowsLoadedAtMs: Long = 0L
    private val hiddenProgressShowsMutex = Mutex()
    /** Maps any content key (tmdb:X, trakt:X, imdb) to a Trakt-accepted path ID (slug or trakt numeric). */
    @Volatile
    private var showIdToTraktPathId: Map<String, String> = emptyMap()
    /** Maps each content ID to its sibling IDs from the same Trakt show (e.g. IMDB ↔ TMDB). */
    @Volatile
    private var showIdSiblingsMap: Map<String, Set<String>> = emptyMap()
    private val hasLoadedRemoteProgress = MutableStateFlow(false)
    private val cacheMutex = Mutex()
    private val snapshotRefreshMutex = Mutex()
    private val metadataMutex = Mutex()
    private val watchedMoviesMutex = Mutex()
    private val watchedShowSeedsMutex = Mutex()
    private val watchedPagePermits = Semaphore(4)
    private val episodeProgressMutex = Mutex()
    private val inFlightMetadataKeys = mutableSetOf<String>()
    private val inFlightEpisodeProgressKeys = mutableSetOf<String>()
    private val episodeProgressLastAttemptAtMs = com.nuvio.tv.livetv.data.boundedCache<String, Long>(256)
    private val serviceStartedAtMs = SystemClock.elapsedRealtime()
    /** Grace period after service creation before we allow an empty emission from
     *  [observeAllProgress]. Gives the first Trakt fetch time to complete so the
     *  CW pipeline doesn't flash an empty state. After this window, an empty list
     *  is emitted so the pipeline can fall back to the disk cache. */
    private val initialLoadGracePeriodMs = 8_000L
    private var cachedMoviesPlayback: TimedCache<List<TraktPlaybackItemDto>>? = null
    private var cachedEpisodesPlayback: TimedCache<List<TraktPlaybackItemDto>>? = null
    private var cachedUserStats: TimedCache<TraktCachedStats>? = null
    private var forceRefreshUntilMs: Long = 0L
    private var watchedMoviesUpdatedAtMs: Long = 0L
    private var watchedMoviesLastAttemptAtMs: Long = 0L
    private var hasLoadedWatchedMovies: Boolean = false
    private var watchedMoviesStale: Boolean = true
    private var watchedShowSeedsUpdatedAtMs: Long = 0L
    private var watchedShowSeedsLastAttemptAtMs: Long = 0L
    private var hasLoadedWatchedShowSeeds: Boolean = false
    private var watchedShowSeedsStale: Boolean = true
    @Volatile
    private var lastFastSyncRequestMs: Long = 0L
    @Volatile
    private var lastKnownActivityFingerprint: String? = null
    @Volatile
    private var lastKnownMoviesWatchedAt: String? = null
    @Volatile
    private var lastKnownEpisodeActivityFingerprint: String? = null
    /** Set when last_activities changed and cleared once a refresh completes, so a
     *  cancelled refresh does not leave that change unfetched. */
    @Volatile
    private var activityRefreshPending: Boolean = false
    /** Set when a forced refresh completes. The next requested refresh at or after this time refetches
     *  playback and history once more, in case Trakt had not caught up with the action yet. */
    @Volatile
    private var progressRecheckAtMs: Long = 0L
    @Volatile
    private var lastManualRefreshSignalMs: Long = 0L
    @Volatile
    private var metadataWarmupScheduled: Boolean = false
    private val episodeProgressActivityVersion = AtomicLong(0L)
    /** Monotonically increasing generation counter. Incremented on every profile
     *  switch via [resetProfileScopedState]. Captured at the start of
     *  [refreshRemoteSnapshot] and checked before writing to shared state —
     *  prevents stale results from cancelled-but-still-running async work
     *  from overwriting the new profile's data. */
    private val refreshGeneration = AtomicLong(0L)
    private val mappingSemaphore = Semaphore(MAPPING_CONCURRENCY)

    private val playbackCacheTtlMs = 30_000L
    /** How long after a watch action refreshes are forced. */
    @VisibleForTesting
    internal var forceRefreshWindowMs = 30_000L
    private val userStatsCacheTtlMs = Long.MAX_VALUE
    private val watchedMoviesCacheTtlMs = 10 * 60_000L
    private val watchedMoviesFetchThrottleMs = 15_000L
    private val episodeProgressCacheTtlMs = 5 * 60_000L
    private val episodeProgressFetchThrottleMs = 15_000L
    private val optimisticTtlMs = 3 * 60_000L
    private val initialMetadataHydrationDelayMs = 3_000L
    private val maxRecentEpisodeHistoryEntries = 300
    private val metadataHydrationLimit = 110
    private val metadataFetchSemaphore = Semaphore(5)
    private val fastSyncThrottleMs = 3_000L
    private val manualRefreshSignalThrottleMs = 2_000L
    @Volatile
    private var continueWatchingWindowDays: Int = TraktSettingsDataStore.DEFAULT_CONTINUE_WATCHING_DAYS_CAP

    init {
        scope.launch {
            var isInitialEmission = true
            profileManager.activeProfileId
                .collectLatest {
                    if (isInitialEmission) {
                        // The initial emission is the current profile loaded from storage
                        // on cold start. Don't emit a refresh signal here — the refresh
                        // loop's onStart already fires the first fetch, and emitting here
                        // would cancel that in-flight fetch via collectLatest.
                        isInitialEmission = false
                        return@collectLatest
                    }
                    resetProfileScopedState()
                    refreshSignals.tryEmit(Unit)
                }
        }
        scope.launch {
            traktSettingsDataStore.continueWatchingDaysCap.collectLatest { days ->
                continueWatchingWindowDays = days
            }
        }
        scope.launch {
            traktRefreshEvents(refreshSignals).collectLatest {
                try {
                    if (!traktAuthService.getCurrentAuthState().isAuthenticated) {
                        trace("refresh skipped: not signed in to Trakt")
                        return@collectLatest
                    }
                    refreshRemoteSnapshot()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to refresh remote snapshot", e)
                }
            }
        }
    }

    private fun isAllHistoryWindow(): Boolean {
        return continueWatchingWindowDays == TraktSettingsDataStore.CONTINUE_WATCHING_DAYS_CAP_ALL
    }

    private suspend fun resetProfileScopedState() {
        confirmedPlayback = null
        nativeEpisodePlayback.value = null
        confirmedHistoryProfile = null
        remoteProgress.value = emptyList()
        optimisticProgress.value = emptyMap()
        metadataState.value = emptyMap()
        watchedMoviesState.value = MovieHistory()
        histories.value = emptyMap()
        hiddenProgressShowIds.value = emptySet()
        hasLoadedRemoteProgress.value = false
        showIdToTraktPathId = emptyMap()
        showIdSiblingsMap = emptyMap()
        hiddenProgressShowsLoadedAtMs = 0L
        forceRefreshUntilMs = 0L
        watchedMoviesUpdatedAtMs = 0L
        watchedMoviesLastAttemptAtMs = 0L
        hasLoadedWatchedMovies = false
        watchedMoviesStale = true
        watchedShowSeedsUpdatedAtMs = 0L
        watchedShowSeedsLastAttemptAtMs = 0L
        hasLoadedWatchedShowSeeds = false
        watchedShowSeedsStale = true
        lastFastSyncRequestMs = 0L
        lastKnownActivityFingerprint = null
        lastKnownMoviesWatchedAt = null
        lastKnownEpisodeActivityFingerprint = null
        activityRefreshPending = false
        progressRecheckAtMs = 0L
        lastManualRefreshSignalMs = 0L
        metadataWarmupScheduled = false
        episodeProgressActivityVersion.set(0L)
        refreshGeneration.incrementAndGet()

        cacheMutex.withLock {
            cachedMoviesPlayback = null
            cachedEpisodesPlayback = null
            cachedUserStats = null
        }
        metadataMutex.withLock {
            inFlightMetadataKeys.clear()
        }
        watchedMoviesMutex.withLock {
            // No-op lock boundary for watched-movie fetch state reset above.
        }
        watchedShowSeedsMutex.withLock {
            histories.value = emptyMap()
            // No-op lock boundary for watched-show fetch state reset above.
        }
        episodeProgressMutex.withLock {
            inFlightEpisodeProgressKeys.clear()
            episodeProgressLastAttemptAtMs.clear()
        }
    }

    private fun recentWatchWindowMs(): Long? {
        if (isAllHistoryWindow()) return null
        return continueWatchingWindowDays.toLong() * 24L * 60L * 60L * 1000L
    }

    suspend fun refreshNow() {
        val now = System.currentTimeMillis()
        forceRefreshUntilMs = now + forceRefreshWindowMs
        if (now - lastManualRefreshSignalMs < manualRefreshSignalThrottleMs) {
            trace("refreshNow: suppressed duplicate signal (${now - lastManualRefreshSignalMs}ms since last)")
            return
        }
        lastManualRefreshSignalMs = now
        trace("refreshNow: emitting signal, force window active for 30s")
        refreshSignals.emit(Unit)
    }

    /** Full cache invalidation + refresh. Called on Activity cold-start (warm process). */
    suspend fun invalidateAndRefresh() {
        trace("invalidateAndRefresh: resetting fingerprints and caches")
        lastKnownActivityFingerprint = null
        lastKnownMoviesWatchedAt = null
        lastKnownEpisodeActivityFingerprint = null
        watchedMoviesStale = true
        watchedShowSeedsStale = true
        cachedMoviesPlayback = null
        cachedEpisodesPlayback = null
        forceRefreshUntilMs = System.currentTimeMillis() + forceRefreshWindowMs
        lastManualRefreshSignalMs = 0L
        if (SystemClock.elapsedRealtime() - serviceStartedAtMs > 5_000L) {
            refreshSignals.emit(Unit)
        }
    }

    suspend fun getCachedStats(forceRefresh: Boolean = false): TraktCachedStats? {
        val now = System.currentTimeMillis()
        cacheMutex.withLock {
            val cached = cachedUserStats
            if (!forceRefresh && cached != null && now - cached.updatedAtMs <= userStatsCacheTtlMs) {
                return cached.value
            }
        }

        val response = traktAuthService.executeAuthorizedRequest { authHeader ->
            traktApi.getUserStats(authorization = authHeader, id = "me")
        } ?: return null

        if (!response.isSuccessful) return null
        val body = response.body() ?: return null

        val totalMinutes = (body.movies?.minutes ?: 0) + (body.episodes?.minutes ?: 0)
        val stats = TraktCachedStats(
            moviesWatched = body.movies?.watched ?: 0,
            showsWatched = body.shows?.watched ?: 0,
            episodesWatched = body.episodes?.watched ?: 0,
            totalWatchedHours = totalMinutes / 60
        )

        cacheMutex.withLock {
            cachedUserStats = TimedCache(value = stats, updatedAtMs = now)
        }
        return stats
    }

    fun applyOptimisticProgress(progress: WatchProgress) {
        val now = System.currentTimeMillis()
        val derivedPercent = when {
            progress.progressPercent != null -> progress.progressPercent
            progress.duration > 0L -> ((progress.position.toFloat() / progress.duration.toFloat()) * 100f)
            else -> null
        }?.coerceIn(0f, 100f)

        val optimistic = progress.copy(
            progressPercent = derivedPercent,
            source = WatchProgress.SOURCE_TRAKT_PLAYBACK
        )

        optimisticProgress.update { current ->
            current.toMutableMap().apply {
                this[progressKey(optimistic)] = OptimisticProgressEntry(
                    progress = optimistic,
                    expiresAtMs = now + optimisticTtlMs
                )
            }
        }
        requestFastSync()
    }

    /**
     * Updates the optimistic progress state WITHOUT triggering a fast sync.
     * Use this for periodic in-playback saves where we only need the local
     * UI (Continue Watching) to reflect the current position, but don't need
     * to force a full remote refresh cycle.
     */
    fun updateOptimisticProgressQuietly(progress: WatchProgress) {
        val now = System.currentTimeMillis()
        val derivedPercent = when {
            progress.progressPercent != null -> progress.progressPercent
            progress.duration > 0L -> ((progress.position.toFloat() / progress.duration.toFloat()) * 100f)
            else -> null
        }?.coerceIn(0f, 100f)

        val optimistic = progress.copy(
            progressPercent = derivedPercent,
            source = WatchProgress.SOURCE_TRAKT_PLAYBACK
        )

        optimisticProgress.update { current ->
            current.toMutableMap().apply {
                this[progressKey(optimistic)] = OptimisticProgressEntry(
                    progress = optimistic,
                    expiresAtMs = now + optimisticTtlMs
                )
            }
        }
    }

    fun applyOptimisticRemoval(contentId: String, season: Int?, episode: Int?) {
        val contentKeyPrefix = contentId.trim()
        optimisticProgress.update { current ->
            current.filterKeys { key ->
                if (season != null && episode != null) {
                    key != "${contentKeyPrefix}_s${season}e${episode}"
                } else {
                    key != contentKeyPrefix && !key.startsWith("${contentKeyPrefix}_s")
                }
            }
        }
        requestFastSync()
    }

    fun clearOptimistic() {
        optimisticProgress.value = emptyMap()
    }

    fun observeAllProgress(): Flow<List<WatchProgress>> {
        val gracePeriodExpired = flow {
            emit(false)
            val remaining = initialLoadGracePeriodMs - (SystemClock.elapsedRealtime() - serviceStartedAtMs)
            if (remaining > 0) delay(remaining)
            emit(true)
        }.distinctUntilChanged()

        val effectiveLoaded = combine(
            hasLoadedRemoteProgress,
            gracePeriodExpired
        ) { loaded, expired -> loaded || expired }

        return combine(
            remoteProgress,
            optimisticProgress,
            metadataState,
            effectiveLoaded,
            hiddenProgressShowIds
        ) { remote, optimistic, metadata, loaded, hiddenIds ->
            val now = System.currentTimeMillis()
            val validOptimistic = optimistic
                .filterValues { it.expiresAtMs > now }
                .mapValues { it.value.progress }

            // Avoid emitting a transient empty state before first remote fetch
            // completes. Once the grace period expires, emit an empty list so
            // the CW pipeline can fall back to its disk cache instead of
            // blocking indefinitely.
            if (!loaded && remote.isEmpty() && validOptimistic.isEmpty()) {
                return@combine null
            }

            val mergedByKey = linkedMapOf<String, WatchProgress>()
            remote.forEach { mergedByKey[progressKey(it)] = it }
            validOptimistic.forEach { (key, value) -> mergedByKey[key] = value }
            val result = mergedByKey.values
                .filter { !isShowHiddenFromProgress(it.contentId) }
                .map { enrichWithMetadata(it, metadata) }
                .sortedByDescending { it.lastWatched }
            result
        }
            .filterNotNull()
            .distinctUntilChanged()
    }

    fun observeRemoteProgressLoaded(): Flow<Boolean> {
        return combine(hasLoadedRemoteProgress, confirmedHistory,
            profileManager.activeProfileId) { playback, historyProfile, active -> playback && historyProfile == active }
            .distinctUntilChanged()
    }

    internal fun confirmedContinueWatchingProgress(): List<WatchProgress> = remoteProgress.value

    fun observeWatchedShowSeeds(): Flow<List<WatchProgress>> {
        return combine(
            histories, layoutPreferenceDataStore.nextUpFromFurthestEpisode,
            hiddenProgressShowIds
        ) { history, furthest, _ ->
            history.values.asSequence().filterNot { isShowHiddenFromProgress(it.contentId) }
                .mapNotNull { it.seed(furthest) }.sortedByDescending { it.lastWatched }.toList()
        }.onStart {
            scope.launch { getWatchedShowSeedsSnapshot(forceRefresh = false) }
        }.distinctUntilChanged()
    }

    internal fun completedNextUpHistory(contentId: String): List<WatchProgress> {
        val show = histories.value.history(contentId) ?: return emptyList()
        return show.watched.map { (episode, at) -> show.completion(episode, at) }
    }

    /**
     * Returns the per-show watched episodes from the last /sync/watched/shows fetch.
     * Keys are content IDs, values are sets of (season, episode) pairs.
     */
    fun getWatchedShowEpisodes(): Map<String, Set<Pair<Int, Int>>> = buildMap {
        histories.value.values.forEach { show ->
            if (show.watched.isNotEmpty()) show.aliases.forEach { put(it, show.watched.keys) }
        }
    }

    /**
     * Returns sibling ID mapping from Trakt: each content ID maps to its
     * alternate IDs from the same show (e.g. IMDB ↔ TMDB ↔ Trakt).
     */
    fun getShowIdSiblings(): Map<String, Set<String>> = showIdSiblingsMap

    fun cachedWatchedShowIds(profileId: Int, watchedDuring: LongRange?): Set<String> {
        if (confirmedHistoryProfile != profileId || profileManager.activeProfileId.value != profileId) return emptySet()
        return histories.value.values.filter { history -> history.watched.isNotEmpty() &&
            (watchedDuring == null || history.watched.values.any { it in watchedDuring }) }.flatMapTo(mutableSetOf()) { it.aliases }
    }

    fun observeEpisodeProgress(contentId: String): Flow<Map<Pair<Int, Int>, WatchProgress>> {
        val cacheKey = canonicalLookupKey(contentId)
        return combine(histories, optimisticProgress) { state, optimistic ->
            val now = System.currentTimeMillis()
            val merged = state.history(cacheKey)?.progress(native = false).orEmpty().toMutableMap()
            optimistic.values
                .asSequence()
                .filter { it.expiresAtMs > now }
                .map { it.progress }
                .filter { progress ->
                    progress.season != null &&
                        progress.episode != null &&
                        canonicalLookupKey(progress.contentId) == cacheKey
                }
                .forEach { progress ->
                    val season = progress.season ?: return@forEach
                    val episode = progress.episode ?: return@forEach
                    merged[season to episode] = progress
                }
            merged as Map<Pair<Int, Int>, WatchProgress>
        }
            .onStart {
                ensureEpisodeProgressSnapshot(contentId = cacheKey, forceRefresh = false)
            }
            .distinctUntilChanged()
    }

    /** Original Trakt coordinates from the same snapshot, before addon remapping.
     * TVDB translation needs these to preserve distinct parts when an addon combines them. */
    fun observeCanonicalEpisodeProgress(contentId: String): Flow<Map<Pair<Int, Int>, WatchProgress>> {
        val key = canonicalLookupKey(contentId)
        // Absence means not loaded, not "no watched episodes". In particular,
        // a CW first() consumer must not conclude the show ended before this fetch.
        return histories.map { state -> state.history(key)?.takeIf { it.details != null }?.progress(native = true) }.filterNotNull()
            .onStart { ensureEpisodeProgressSnapshot(key, forceRefresh = false) }
            .distinctUntilChanged()
    }

    /** TVDB may split one native episode. A replay of its first part and an older
     * completion of the rest must both reach the selected-order projection. */
    fun observeCanonicalWatchRecords(contentId: String): Flow<List<WatchProgress>> {
        val key = canonicalLookupKey(contentId)
        val profile = profileManager.activeProfileId.value
        return combine(histories, nativeEpisodePlayback, confirmedHistory) { state, playback, confirmed ->
            val show = state.history(key)
            if (profileManager.activeProfileId.value != profile || (show?.details == null && confirmed != profile)) return@combine null
            val aliases = show?.aliases ?: setOf(key)
            val pauses = playback?.takeIf { it.profile == profile }?.rows?.mapNotNull { row ->
                if (mediaLookupKeys(row.show?.ids).any(aliases::contains)) mapPlaybackEpisode(row, applyAddonRemap = false) else null
            } ?: show?.details?.playback.orEmpty().map { it.first }
            show?.watched?.map { (episode, at) -> show.completion(episode, at) }.orEmpty() + pauses
        }.filterNotNull().onStart {
            if (confirmedHistoryProfile != profile) {
                ensureEpisodeProgressSnapshot(key, forceRefresh = false)
            } else {
                // The Home fetch can be date-limited. Details also needs older pauses;
                // one unbounded request serves every show through the shared playback cache.
                val rows = canonicalPlaybackMutex.withLock { getPlayback("episodes") }.orEmpty()
                if (histories.value.history(key)?.watched.isNullOrEmpty() &&
                    rows.any { key in mediaLookupKeys(it.show?.ids) }) {
                    ensureEpisodeProgressSnapshot(key, forceRefresh = false)
                }
            }
        }.distinctUntilChanged()
    }

    fun observeAiredEpisodes(contentId: String): Flow<List<Pair<Int, Int>>> {
        val cacheKey = canonicalLookupKey(contentId)
        return histories
            .map { state -> state.history(cacheKey)?.details?.airedEpisodes.orEmpty() }
            .onStart {
                scope.launch {
                    ensureEpisodeProgressSnapshot(contentId = cacheKey, forceRefresh = false)
                }
            }
            .distinctUntilChanged()
    }

    fun observeEpisodeProgressLoaded(contentId: String): Flow<Boolean> {
        val cacheKey = canonicalLookupKey(contentId)
        return histories
            .map { state -> state.history(cacheKey)?.details?.hasCompletedSnapshot == true }
            .distinctUntilChanged()
    }

    suspend fun getEpisodeProgressSnapshot(
        contentId: String
    ): Map<Pair<Int, Int>, WatchProgress> {
        return ensureEpisodeProgressSnapshot(
            contentId = contentId,
            forceRefresh = false
        )
    }

    fun observeMovieWatched(contentId: String, videoId: String? = null): Flow<Boolean> {
        val rawKey = contentId.trim()
        val canonicalKey = canonicalLookupKey(rawKey)
        val videoCanonicalKey = videoId?.takeIf { it.isNotBlank() && it != contentId }
            ?.let { canonicalLookupKey(it) }

        return combine(watchedMoviesState, optimisticProgress) { watchedMovies, optimistic ->
            val optimisticEntry = optimistic[rawKey]?.progress
                ?: optimistic[canonicalKey]?.progress
                ?: videoCanonicalKey?.let { optimistic[it]?.progress }
            when {
                optimisticEntry?.isCompleted() == true -> true
                optimisticEntry?.isInProgress() == true -> false
                else -> rawKey in watchedMovies.byId || canonicalKey in watchedMovies.byId ||
                    (videoCanonicalKey != null && videoCanonicalKey in watchedMovies.byId)
            }
        }
            .onStart { isMovieWatched(rawKey, videoId) }
            .distinctUntilChanged()
    }

    fun observeAllWatchedMovieIds(): Flow<Set<String>> {
        return combine(watchedMoviesState, optimisticProgress) { watchedMovies, optimistic ->
            val result = watchedMovies.byId.keys.toMutableSet()
            optimistic.forEach { (key, entry) ->
                when {
                    entry.progress.isCompleted() -> result.add(key)
                    entry.progress.isInProgress() -> result.remove(key)
                }
            }
            result as Set<String>
        }
            .onStart {
                scope.launch { getWatchedMoviesSnapshot(forceRefresh = false) }
            }
            .distinctUntilChanged()
    }

    suspend fun markAsWatched(
        progress: WatchProgress,
        title: String?,
        year: Int?,
        nativeNumbering: Boolean = false,
        requireAdded: Boolean = false
    ) {
        Log.d(TAG, "markAsWatched: contentId=${progress.contentId} videoId=${progress.videoId} " +
            "season=${progress.season} episode=${progress.episode} " +
            "contentType=${progress.contentType} title=$title year=$year")

        val effectiveInitialProgress = if (!nativeNumbering && isSeriesEpisodeProgress(progress)) {
            val remapped = resolveCanonicalEpisodeMapping(progress)
            if (remapped != null && (remapped.season != progress.season || remapped.episode != progress.episode)) {
                Log.d(TAG, "markAsWatched: proactive remap from s=${progress.season} e=${progress.episode} " +
                    "to s=${remapped.season} e=${remapped.episode}")
                progress.copy(
                    season = remapped.season,
                    episode = remapped.episode,
                    videoId = remapped.videoId ?: progress.videoId
                )
            } else {
                progress
            }
        } else {
            progress
        }

        val body = buildHistoryAddRequest(effectiveInitialProgress, title, year)
        if (body == null) {
            check(!requireAdded) { "No Trakt identity for offline completion" }
            Log.w(TAG, "markAsWatched: insufficient Trakt IDs for contentId=${progress.contentId} videoId=${progress.videoId} — skipping")
            return
        }

        val isSeriesEpisode = isSeriesEpisodeProgress(effectiveInitialProgress)
        Log.d(TAG, "markAsWatched REQUEST: shows=${body.shows?.map { show ->
            "ids=${show.ids} title=${show.title} year=${show.year} seasons=${show.seasons?.map { s ->
                "number=${s.number} episodes=${s.episodes?.map { e -> "number=${e.number} watchedAt=${e.watchedAt}" }}"
            }}"
        }} movies=${body.movies?.map { m -> "ids=${m.ids} title=${m.title}" }}")

        val response = traktAuthService.executeAuthorizedWriteRequest { authHeader ->
            traktApi.addHistory(authHeader, body)
        } ?: throw IllegalStateException(appContext.getString(com.nuvio.tv.R.string.trakt_error_request_failed))

        var responseBody = response.body()
        val initialFailure = !response.isSuccessful || hasHistoryAddNotFound(responseBody)
        var effectiveResponseCode = response.code()
        Log.d(TAG, "markAsWatched RESPONSE: code=${response.code()} " +
            "added=[movies=${responseBody?.added?.movies} episodes=${responseBody?.added?.episodes} " +
            "shows=${responseBody?.added?.shows} seasons=${responseBody?.added?.seasons}] " +
            "notFound=[movies=${responseBody?.notFound?.movies?.map { it.ids }} " +
            "shows=${responseBody?.notFound?.shows?.map { it.ids }} " +
            "episodes=${responseBody?.notFound?.episodes?.map { "s=${it.season} e=${it.number} ids=${it.ids}" }}]")

        val shouldRetryRemap = !nativeNumbering && isSeriesEpisode && (
            !response.isSuccessful ||
                hasHistoryAddNotFound(responseBody) ||
                !hasSuccessfulHistoryAdd(responseBody)
        )
        var recoveredByRemap = false
        var effectiveProgress = effectiveInitialProgress
        if (shouldRetryRemap) {
            // Fallback: if proactive remap failed, try remapping from original progress
            val remappedAttempt = attemptEpisodeRemapHistoryAdd(
                progress = progress,
                title = title,
                year = year
            )
            if (remappedAttempt != null) {
                responseBody = remappedAttempt.response.body()
                effectiveResponseCode = remappedAttempt.response.code()
                recoveredByRemap =
                    remappedAttempt.response.isSuccessful &&
                    !hasHistoryAddNotFound(responseBody) &&
                    hasSuccessfulHistoryAdd(responseBody)
                if (recoveredByRemap && remappedAttempt.remappedEpisode != null) {
                    effectiveProgress = progress.copy(
                        season = remappedAttempt.remappedEpisode.season,
                        episode = remappedAttempt.remappedEpisode.episode,
                        videoId = remappedAttempt.remappedEpisode.videoId ?: progress.videoId
                    )
                }
            }
        }

        if (initialFailure && !recoveredByRemap) {
            throw IllegalStateException(appContext.getString(com.nuvio.tv.R.string.trakt_error_mark_watched_failed, effectiveResponseCode))
        }
        if (!hasSuccessfulHistoryAdd(responseBody)) {
            check(!requireAdded) { "Trakt did not acknowledge the offline completion" }
            trace("markAsWatched: Trakt accepted request with no new history rows (code=$effectiveResponseCode)")
        }

        if (progress.contentType.equals("movie", ignoreCase = true)) {
            setMovieWatchedInCache(effectiveProgress.contentId, watched = true)
        } else if (
            progress.contentType.equals("series", ignoreCase = true) ||
            progress.contentType.equals("tv", ignoreCase = true)
        ) {
            val season = effectiveProgress.season
            val episode = effectiveProgress.episode
            if (season != null && episode != null) {
                commitHistory(effectiveProgress.contentId, mapOf((season to episode) to effectiveProgress.lastWatched),
                    title = effectiveProgress.name)
            }
        }
        // Invalidate playback cache and remove completed item from CW immediately.
        cachedMoviesPlayback = null
        cachedEpisodesPlayback = null
        val completedKey = progressKey(effectiveProgress)
        remoteProgress.update { current ->
            current.filter { progressKey(it) != completedKey }
        }
        refreshNow()
    }

    suspend fun isMovieWatched(contentId: String, videoId: String? = null): Boolean {
        val rawKey = contentId.trim()
        if (rawKey.isBlank()) return false
        val canonicalKey = canonicalLookupKey(rawKey)
        val videoCanonicalKey = videoId?.takeIf { it.isNotBlank() && it != contentId }
            ?.let { canonicalLookupKey(it) }

        val optimistic = optimisticProgress.value[rawKey]?.progress
            ?: optimisticProgress.value[canonicalKey]?.progress
            ?: videoCanonicalKey?.let { optimisticProgress.value[it]?.progress }
        if (optimistic?.isCompleted() == true) return true

        val watchedMovies = getWatchedMoviesSnapshot(forceRefresh = false)
        return watchedMovies.contains(rawKey)
            || watchedMovies.contains(canonicalKey)
            || (videoCanonicalKey != null && watchedMovies.contains(videoCanonicalKey))
    }

    internal suspend fun removeDatedWatchEvent(target: TrackingMediaReference,
        event: com.nuvio.tv.core.tracking.TrackingWatchEvent): Boolean {
        val profile = event.profileId ?: profileManager.activeProfileId.value
        check(profileManager.activeProfileId.value == profile)
        val parent = requireNotNull(target.catalog)
        val episode = requireNotNull(target.episode)
        fun parentMatches(ids: TraktIdsDto?) = normalizeContentId(ids) == parent.contentId ||
            target.ids.trakt != null && ids?.trakt?.toLong() == target.ids.trakt
        fun episodeMatches(row: TraktEpisodeDto?) = row != null && when {
            episode.traktId != null -> row.ids?.trakt == episode.traktId
            else -> row.season == episode.season && row.number == episode.number
        }
        val sessions = mutableListOf<TraktPlaybackItemDto>()
        var page = 1
        do {
            val response = requireNotNull(traktAuthService.executeAuthorizedRequest {
                traktApi.getPlayback(it, "episodes", page = page, limit = 100)
            })
            check(response.isSuccessful)
            sessions += requireNotNull(response.body())
            page++
        } while (page <= (response.headers()["X-Pagination-Page-Count"]?.toIntOrNull() ?: 1))
        val pauses = sessions.filter { parentMatches(it.show?.ids) && episodeMatches(it.episode) &&
            exactWatchTime(it.pausedAt)?.let(event::contains) == true &&
            (event.progress.traktPlaybackId == null || it.id == event.progress.traktPlaybackId) }
        check(pauses.size <= 1) { "Ambiguous playback event" }
        val plays = mutableListOf<com.nuvio.tv.data.remote.dto.trakt.TraktUserEpisodeHistoryItemDto>()
        page = 1
        do {
            val response = requireNotNull(traktAuthService.executeAuthorizedRequest {
                traktApi.getEpisodeHistory(it, page = page, limit = 1000,
                    startAt = java.time.Instant.ofEpochMilli(event.from).toString(),
                    endAt = java.time.Instant.ofEpochMilli(event.through).toString())
            })
            check(response.isSuccessful)
            plays += requireNotNull(response.body())
            page++
        } while (page <= (response.headers()["X-Pagination-Page-Count"]?.toIntOrNull() ?: 1))
        val completed = event.completionExpected || event.progress.source in setOf(WatchProgress.SOURCE_TRAKT_HISTORY, WatchProgress.SOURCE_TRAKT_SHOW_PROGRESS)
        val matching = plays.filter { completed && parentMatches(it.show?.ids) && episodeMatches(it.episode) &&
            exactWatchTime(it.watchedAt)?.let(event::contains) == true &&
            (event.progress.source !in setOf(WatchProgress.SOURCE_TRAKT_HISTORY, WatchProgress.SOURCE_TRAKT_SHOW_PROGRESS) ||
                exactWatchTime(it.watchedAt) == event.progress.lastWatched) }
        check(matching.size <= 1) { "Ambiguous history event" }
        check(profileManager.activeProfileId.value == profile)
        for (pause in pauses) {
            val result = traktAuthService.executeAuthorizedWriteRequest { traktApi.deletePlayback(it, requireNotNull(pause.id)) }
            check(result?.isSuccessful == true || result?.code() == 404)
        }
        for (play in matching) {
            val result = traktAuthService.executeAuthorizedWriteRequest { traktApi.removeHistoryPlay(it,
                com.nuvio.tv.data.remote.dto.trakt.TraktHistoryPlayRemoval(listOf(requireNotNull(play.id)))) }
            check(result?.isSuccessful == true && result.body()?.deleted?.episodes == 1)
        }
        val removed = pauses.isNotEmpty() || matching.isNotEmpty()
        if (removed) {
            remoteProgress.update { rows -> rows.filterNot { row -> event.contains(row.lastWatched) &&
                row.contentId == parent.contentId && (row.traktPlaybackId in pauses.map { it.id } ||
                    row.season == episode.season && row.episode == episode.number) } }
            optimisticProgress.update { rows -> rows.filterValues { value -> !(value.progress.contentId == parent.contentId &&
                value.progress.season == episode.season && value.progress.episode == episode.number && event.contains(value.progress.lastWatched)) } }
            cacheMutex.withLock { cachedEpisodesPlayback = null }
            episodeProgressActivityVersion.incrementAndGet()
            watchedShowSeedsStale = true
            ensureEpisodeProgressSnapshot(parent.contentId, forceRefresh = true)
        }
        return if (completed) matching.isNotEmpty() || event.progress.source == WatchProgress.SOURCE_TRAKT_HISTORY
            else pauses.isNotEmpty() || event.progress.traktPlaybackId != null
    }

    suspend fun removeLastEpisodeWatch(profileId: Int, event: WatchProgress) {
        require(event.hasRemovableTraktWatch())
        check(profileManager.activeProfileId.value == profileId)
        if (event.source == WatchProgress.SOURCE_TRAKT_PLAYBACK) {
            val target = com.nuvio.tv.core.tracking.buildTrackingMediaReference("series", event.contentId, event.videoId,
                seasonNumber = event.season, episodeNumber = event.episode)
            removeEpisodePause(target, event, expectedProfile = profileId)
        } else {
            val episodeId = event.traktEpisodeId ?: run {
                val native = requireNotNull(event.traktHistoryEpisode)
                val seasons = traktAuthService.executeAuthorizedRequest {
                    traktApi.getShowSeasons(it, requireNotNull(event.traktShowId).toString(), "episodes,full")
                }
                check(seasons?.isSuccessful == true)
                requireNotNull(seasons.body()?.singleOrNull { it.number == native.season }
                    ?.episodes?.singleOrNull { it.number == native.episode }?.ids?.trakt)
            }
            val history = traktAuthService.executeAuthorizedRequest { traktApi.getHistoryById(it, "episodes", episodeId.toString()) }
            check(history?.isSuccessful == true)
            val plays = requireNotNull(history.body())
            val latest = plays.firstOrNull()
            check(latest?.episode?.ids?.trakt == episodeId && exactWatchTime(latest.watchedAt) == event.lastWatched) {
                "The last watch has changed"
            }
            check(plays.count { exactWatchTime(it.watchedAt) == event.lastWatched } == 1) { "Ambiguous watch time" }
            check(profileManager.activeProfileId.value == profileId)
            val result = traktAuthService.executeAuthorizedWriteRequest {
                traktApi.removeHistoryPlay(it, com.nuvio.tv.data.remote.dto.trakt.TraktHistoryPlayRemoval(listOf(requireNotNull(latest.id))))
            }
            check(result?.isSuccessful == true && result.body()?.deleted?.episodes == 1)
        }
        if (profileManager.activeProfileId.value != profileId) return
        cacheMutex.withLock { cachedEpisodesPlayback = null }
        episodeProgressActivityVersion.incrementAndGet()
        watchedShowSeedsStale = true
        ensureEpisodeProgressSnapshot(event.contentId, forceRefresh = true)
        refreshNow()
    }

    suspend fun removeEpisodePause(target: TrackingMediaReference, resume: WatchProgress, expectedProfile: Int? = null,
        guard: com.nuvio.tv.core.tracking.EpisodePauseGuard? = null) {
        check(guard == null || profileManager.activeProfileId.value == guard.profileId)
        val episode = requireNotNull(target.episode)
        val parent = requireNotNull(target.catalog)
        val mapping = if (parent.providerDefault) null else resolveCanonicalEpisodeMapping(resume)
        val sessions = mutableListOf<TraktPlaybackItemDto>()
        var page = 1
        do {
            val result = checkNotNull(traktAuthService.executeAuthorizedRequest {
                traktApi.getPlayback(it, "episodes", page = page, limit = 100)
            })
            check(result.isSuccessful)
            sessions += requireNotNull(result.body())
            page++
        } while (page <= (result.headers()["X-Pagination-Page-Count"]?.toIntOrNull() ?: 1))
        val expectedTitle = mapping?.title ?: episode.title
        val latest = sessions.filter { row ->
            guard?.accepts(exactWatchTime(row.pausedAt), row.progress) != false &&
                (normalizeContentId(row.show?.ids) == parent.contentId ||
                (expectedProfile != null && resume.traktShowId != null && resume.traktShowId == row.show?.ids?.trakt)) && row.episode != null &&
                (expectedProfile == null || exactWatchTime(row.pausedAt) == resume.lastWatched) &&
                (resume.traktPlaybackId == null || row.id == resume.traktPlaybackId) && when {
                episode.traktId != null -> row.episode.ids?.trakt == episode.traktId
                resume.traktEpisodeId != null -> row.episode.ids?.trakt == resume.traktEpisodeId
                else -> row.episode.season == (mapping?.season ?: episode.season) &&
                    row.episode.number == (mapping?.episode ?: episode.number) &&
                    (expectedTitle.isNullOrBlank() || row.episode.title.equals(expectedTitle, ignoreCase = true))
            }
        }.maxByOrNull { parseIsoToMillis(it.pausedAt) }
        if (latest == null) {
            check(expectedProfile == null) { "The playback session has changed" }
            return
        }
        check(expectedProfile == null || profileManager.activeProfileId.value == expectedProfile)
        check(guard == null || profileManager.activeProfileId.value == guard.profileId)
        val response = traktAuthService.executeAuthorizedWriteRequest {
            traktApi.deletePlayback(it, requireNotNull(latest.id))
        }
        check(response?.isSuccessful == true || response?.code() == 404)
        refreshNow()
    }

    suspend fun removeProgress(contentId: String, season: Int?, episode: Int?) {
        Log.d(
            TAG,
            "removeProgress start contentId=$contentId season=$season episode=$episode"
        )
        applyOptimisticRemoval(contentId, season, episode)
        val playbackMovies = getPlayback("movies", force = true).orEmpty()
        val playbackEpisodes = getPlayback("episodes", force = true).orEmpty()

        val target = contentId.trim()
        playbackMovies
            .filter { normalizeContentId(it.movie?.ids) == target }
            .forEach { item ->
                item.id?.let { playbackId ->
                    Log.d(TAG, "removeProgress deleting movie playbackId=$playbackId")
                    traktAuthService.executeAuthorizedWriteRequest { authHeader ->
                        traktApi.deletePlayback(authHeader, playbackId)
                    }
                }
            }

        playbackEpisodes
            .filter { item ->
                val sameContent = normalizeContentId(item.show?.ids) == target
                val sameEpisode = if (season != null && episode != null) {
                    item.episode?.season == season && item.episode.number == episode
                } else {
                    true
                }
                sameContent && sameEpisode
            }
            .forEach { item ->
                item.id?.let { playbackId ->
                    Log.d(
                        TAG,
                        "removeProgress deleting episode playbackId=$playbackId s=${item.episode?.season} e=${item.episode?.number}"
                    )
                    traktAuthService.executeAuthorizedWriteRequest { authHeader ->
                        traktApi.deletePlayback(authHeader, playbackId)
                    }
                }
            }

        Log.d(TAG, "removeProgress refreshNow contentId=$contentId")
        refreshNow()
    }

    suspend fun removeFromHistory(contentId: String, videoId: String? = null, season: Int?, episode: Int?, mappingResolved: Boolean = false) {
        Log.d(TAG, "removeFromHistory: contentId=$contentId videoId=$videoId season=$season episode=$episode")
        applyOptimisticRemoval(contentId, season, episode)

        var ids = toTraktIds(parseContentIds(contentId))
        if (!ids.hasAnyId() && !videoId.isNullOrBlank() && videoId != contentId) {
            ids = toTraktIds(parseContentIds(videoId))
        }
        Log.d(TAG, "removeFromHistory: parsed ids=$ids")
        if (!ids.hasAnyId()) {
            Log.d(TAG, "removeFromHistory: no valid Trakt IDs, skipping")
            refreshNow()
            return
        }

        val likelySeries = season != null && episode != null

        val removeBody = if (likelySeries) {
            TraktHistoryRemoveRequestDto(
                shows = listOf(
                    TraktHistoryShowRemoveDto(
                        ids = ids,
                        seasons = listOf(
                            TraktHistorySeasonRemoveDto(
                                number = season,
                                episodes = listOf(TraktHistoryEpisodeRemoveDto(number = episode))
                            )
                        )
                    )
                )
            )
        } else {
            TraktHistoryRemoveRequestDto(
                movies = listOf(TraktMovieDto(ids = ids))
            )
        }

        Log.d(TAG, "removeFromHistory REQUEST: shows=${removeBody.shows?.map { s ->
            "ids=${s.ids} seasons=${s.seasons?.map { ss -> "number=${ss.number} episodes=${ss.episodes?.map { e -> e.number }}" }}"
        }} movies=${removeBody.movies?.map { it.ids }}")

        val response = traktAuthService.executeAuthorizedWriteRequest { authHeader ->
            traktApi.removeHistory(authHeader, removeBody)
        }
        Log.d(TAG, "removeFromHistory RESPONSE: code=${response?.code()} body=${response?.body()}")

        // If Trakt didn't delete anything for a series episode, retry with remapped
        // numbering (anime where addon S3E12 maps to a different Trakt numbering).
        val responseBody = response?.body()
        var removed = if (response?.isSuccessful == true && (responseBody?.deleted?.episodes ?: 0) > 0 && season != null && episode != null) setOf(season to episode) else emptySet()
        if (!mappingResolved && likelySeries && season != null && episode != null &&
            (responseBody?.deleted?.episodes ?: 0) == 0
        ) {
            val remapped = traktEpisodeMappingService.resolveEpisodeMapping(
                contentId = contentId,
                contentType = "series",
                videoId = videoId,
                season = season,
                episode = episode
            )
            if (remapped != null && (remapped.season != season || remapped.episode != episode)) {
                val remappedBody = TraktHistoryRemoveRequestDto(
                    shows = listOf(
                        TraktHistoryShowRemoveDto(
                            ids = ids,
                            seasons = listOf(
                                TraktHistorySeasonRemoveDto(
                                    number = remapped.season,
                                    episodes = listOf(TraktHistoryEpisodeRemoveDto(number = remapped.episode))
                                )
                            )
                        )
                    )
                )
                val retry = traktAuthService.executeAuthorizedWriteRequest { authHeader ->
                    traktApi.removeHistory(authHeader, remappedBody)
                }
                if ((retry?.body()?.deleted?.episodes ?: 0) > 0) removed = setOf(remapped.season to remapped.episode)
            }
        }

        if (!likelySeries) {
            setMovieWatchedInCache(
                contentId = normalizeContentId(ids = ids, fallback = contentId.trim()),
                watched = false
            )
        } else if (removed.isNotEmpty()) {
            commitHistory(contentId, removed = removed)
        }
        refreshNow()
    }

    internal suspend fun refreshForContinueWatching() {
        forceRefreshUntilMs = System.currentTimeMillis() + 30_000L
        refreshRemoteSnapshot()
        // A successful playback response alone cannot confirm that a saved series
        // has disappeared. This also leaves the next refresh free to retry history.
        if (confirmedHistoryProfile != profileManager.activeProfileId.value || watchedShowSeedsStale) {
            throw IOException("Trakt watched shows have not finished loading")
        }
    }

    @VisibleForTesting
    internal suspend fun refreshRemoteSnapshot() = snapshotRefreshMutex.withLock { refreshRemoteSnapshotLocked() }

    private suspend fun refreshRemoteSnapshotLocked() {
        if (!traktAuthService.isCircuitClosed()) {
            trace("refreshRemoteSnapshot: circuit breaker open, skipping")
            throw IOException("Trakt circuit breaker is open")
        }

        val now = System.currentTimeMillis()
        val forceDeadline = forceRefreshUntilMs
        val force = now < forceDeadline

        // Read last_activities on forced refreshes too, so the fingerprints and stale
        // flags already include this refresh's changes and the next requested refresh skips them.
        val activityChanged = checkActivityChanged()
        if (activityChanged == true) activityRefreshPending = true
        val shouldRefresh = activityRefreshPending ||
            (activityChanged == null && !hasLoadedRemoteProgress.value)
        val progressRecheckDue = !force && progressRecheckAtMs in 1..now
        if (!force && !shouldRefresh && !progressRecheckDue) return
        // With last_activities read, the stale flags say which watched lists changed.
        // Only refetch both when it could not be read.
        val refetchWatched = force && activityChanged == null

        // Capture the generation at the start of the refresh. If the profile
        // switches while this refresh is in-flight (collectLatest cancellation
        // does NOT cancel in-flight HTTP), the generation will have been
        // incremented by resetProfileScopedState. Before writing to shared
        // state, we check the generation — stale results from a cancelled
        // but still-running refresh are silently discarded.
        val generation = refreshGeneration.get()

        supervisorScope {
            val hiddenDeferred = async { runCatching { ensureHiddenProgressShows(force = force) } }

            val watchedMoviesDeferred: Deferred<Set<String>>? = if (refetchWatched || watchedMoviesStale || !hasLoadedWatchedMovies) {
                async {
                    try { getWatchedMoviesSnapshot(forceRefresh = refetchWatched || hasLoadedWatchedMovies) }
                    catch (_: Exception) { emptySet() }
                }
            } else null

            val needSeedsRefresh = refetchWatched || watchedShowSeedsStale || !hasLoadedWatchedShowSeeds
            val progressDeferred = async { fetchAllProgressSnapshot(force = force || progressRecheckDue) }
            val seedsDeferred = if (needSeedsRefresh) {
                async {
                    try { getWatchedShowSeedsSnapshot(forceRefresh = force || hasLoadedWatchedShowSeeds) }
                    catch (error: CancellationException) { throw error }
                    catch (error: Exception) { Log.w(TAG, "Keeping watched shows after a failed refresh", error) }
                }
            } else null

            hiddenDeferred.await()

            val snapshot = try {
                progressDeferred.await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "fetchAllProgressSnapshot failed, keeping existing snapshot", e)
                null
            }
            watchedMoviesDeferred?.let {
                try { it.await() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            }
            seedsDeferred?.let {
                try { it.await() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            }

            if (snapshot == null) {
                // Keep the current snapshot, and let the next requested refresh retry instead of
                // treating this activity change as already fetched.
                lastKnownActivityFingerprint = null
                throw IOException("Progress snapshot fetch failed")
            }

            // Guard: if the profile switched mid-refresh, discard stale data.
            // The generation was incremented by resetProfileScopedState().
            if (refreshGeneration.get() != generation) {
                trace("refreshRemoteSnapshot: discarding stale snapshot (generation changed)")
                return@supervisorScope
            }

            val visibleSnapshot = suppressKnownWatchedPlayback(snapshot)
            remoteProgress.value = visibleSnapshot
            hasLoadedRemoteProgress.value = true
            reconcileOptimistic(visibleSnapshot)
            hydrateMetadata(visibleSnapshot)
            activityRefreshPending = false
            if (progressRecheckDue) progressRecheckAtMs = 0L
            // One completed forced refresh is enough; later changes show up in last_activities.
            // Playback and history are still checked once more after the force window.
            if (force && forceRefreshUntilMs == forceDeadline) {
                forceRefreshUntilMs = 0L
                progressRecheckAtMs = forceDeadline
            }
        }
    }

    /** Returns whether last_activities changed since the last read, or null if it could not be read. */
    private suspend fun checkActivityChanged(): Boolean? {
        val response = traktAuthService.executeAuthorizedRequest { authHeader ->
            traktApi.getLastActivities(authHeader)
        } ?: return null
        if (!response.isSuccessful) return null

        val activities = response.body() ?: return true
        val moviesWatchedAt = activities.movies?.watchedAt
        if (moviesWatchedAt != lastKnownMoviesWatchedAt) {
            watchedMoviesStale = true
            lastKnownMoviesWatchedAt = moviesWatchedAt
            trace("last_activities: movies.watched_at changed -> mark watched-movies cache stale")
        }
        val episodeFingerprint = listOfNotNull(
            activities.episodes?.pausedAt,
            activities.episodes?.watchedAt
        ).joinToString("|")
        if (episodeFingerprint != lastKnownEpisodeActivityFingerprint) {
            lastKnownEpisodeActivityFingerprint = episodeFingerprint
            watchedShowSeedsStale = true
            val version = episodeProgressActivityVersion.incrementAndGet()
            trace("last_activities: episodes changed -> show-progress cache version=$version")
        }
        val fingerprint = listOfNotNull(
            activities.movies?.pausedAt,
            activities.movies?.watchedAt,
            activities.episodes?.pausedAt,
            activities.episodes?.watchedAt
        ).joinToString("|")

        val changed = fingerprint != lastKnownActivityFingerprint
        lastKnownActivityFingerprint = fingerprint
        if (changed) {
            trace("last_activities: fingerprint changed")
        }
        return changed
    }

    private fun Map<String, ShowHistory>.history(key: String): ShowHistory? =
        get(key) ?: values.firstOrNull { key in it.aliases }

    private fun commitHistory(contentId: String, added: Map<Pair<Int, Int>, Long> = emptyMap(),
        removed: Set<Pair<Int, Int>> = emptySet(), title: String = contentId) {
        val key = canonicalLookupKey(contentId)
        histories.update { current ->
            val show = current.history(key) ?: ShowHistory(key, title)
            val changed = added.keys + removed
            val details = show.details?.let { details ->
                details.copy(playback = details.playback.filterNot { (raw, _) -> raw.season to raw.episode in changed })
            }
            current + (show.contentId to show.copy(watched = (show.watched - removed) + added, details = details))
        }
        watchedShowSeedsStale = true
    }

    private suspend fun ensureEpisodeProgressSnapshot(
        contentId: String,
        forceRefresh: Boolean
    ): Map<Pair<Int, Int>, WatchProgress> {
        val cacheKey = canonicalLookupKey(contentId)
        val now = System.currentTimeMillis()

        val generation = refreshGeneration.get()
        val started = histories.value.history(cacheKey)
        var shouldFetch = false

        episodeProgressMutex.withLock {
            val existing = started?.details
            if (!forceRefresh && isEpisodeProgressCacheFresh(existing, now)) {
                trace("episode-progress cache hit: show=$cacheKey episodes=${started?.watched?.size ?: 0}")
                return@withLock
            }

            val lastAttempt = episodeProgressLastAttemptAtMs[cacheKey] ?: 0L
            if (!forceRefresh && now - lastAttempt < episodeProgressFetchThrottleMs) {
                trace("episode-progress fetch throttled: show=$cacheKey delta=${now - lastAttempt}ms")
                return@withLock
            }

            if (!inFlightEpisodeProgressKeys.add(cacheKey)) {
                trace("episode-progress fetch already in-flight: show=$cacheKey")
                return@withLock
            }

            episodeProgressLastAttemptAtMs[cacheKey] = now
            shouldFetch = true
        }

        if (!shouldFetch) {
            return histories.value.history(cacheKey)?.progress(native = false).orEmpty()
        }

        return try {
            trace("episode-progress fetch: show=$cacheKey force=$forceRefresh")
            val result = fetchEpisodeProgressSnapshot(contentId = cacheKey)
            histories.update { current ->
                if (refreshGeneration.get() != generation) return@update current
                val show = current.history(cacheKey) ?: ShowHistory(cacheKey)
                // A mutation or a newer tracker snapshot won while this request was in flight.
                // Keep its history; the fetched catalogue can still supply episode mappings.
                val unchanged = show.watched === started?.watched || (started == null && current.history(cacheKey) == null)
                val details = if (unchanged) result.details else result.details.copy(playback = show.details?.playback.orEmpty())
                current + (show.contentId to show.copy(watched = if (unchanged) result.watched ?: show.watched else show.watched,
                    details = details))
            }
            histories.value.history(cacheKey)?.progress(native = false).orEmpty()
        } catch (e: CancellationException) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                episodeProgressMutex.withLock { episodeProgressLastAttemptAtMs.remove(cacheKey) }
            }
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed to fetch episode progress for show=$cacheKey", e)
            histories.value.history(cacheKey)?.progress(native = false).orEmpty()
        } finally {
            // Cancellation must not leave a show permanently marked as in flight.
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                episodeProgressMutex.withLock { inFlightEpisodeProgressKeys.remove(cacheKey) }
            }
        }
    }

    private fun isEpisodeProgressCacheFresh(
        entry: EpisodeDetails?,
        now: Long
    ): Boolean {
        if (entry == null) return false
        if (!entry.hasCompletedSnapshot) return false
        if (entry.activityVersion != episodeProgressActivityVersion.get()) return false
        return now - entry.updatedAtMs <= episodeProgressCacheTtlMs
    }

    /**
     * Returns true if the given content ID belongs to a show hidden from
     * Trakt's "progress watched" section (i.e. dropped/abandoned shows).
     */
    fun isShowHiddenFromProgress(contentId: String): Boolean {
        val ids = hiddenProgressShowIds.value
        if (ids.isEmpty()) return false
        val canonical = canonicalLookupKey(contentId)
        return ids.contains(contentId) || ids.contains(canonical)
    }

    private suspend fun ensureHiddenProgressShows(force: Boolean) {
        val now = System.currentTimeMillis()
        val ttlMs = 30 * 60_000L // refresh every 30 minutes
        hiddenProgressShowsMutex.withLock {
            if (!force && hiddenProgressShowsLoadedAtMs > 0 && now - hiddenProgressShowsLoadedAtMs < ttlMs) {
                return
            }
        }
        // Keep the previous set on failure; the next refresh retries.
        val ids = fetchHiddenProgressShowIds() ?: return
        hiddenProgressShowsMutex.withLock {
            hiddenProgressShowIds.value = ids
            hiddenProgressShowsLoadedAtMs = System.currentTimeMillis()
        }
        trace("hidden-progress-shows refreshed: ${ids.size} shows")
    }

    private suspend fun fetchHiddenProgressShowIds(): Set<String>? {
        val allIds = mutableSetOf<String>()
        var page = 1
        val limit = 1000
        while (true) {
            val response = traktAuthService.executeAuthorizedRequest { authHeader ->
                traktApi.getHiddenItems(
                    authorization = authHeader,
                    section = "dropped",
                    type = "show",
                    page = page,
                    limit = limit
                )
            } ?: return null
            if (!response.isSuccessful) {
                Log.w(TAG, "fetchDroppedShows: failed code=${response.code()}")
                return null
            }
            val items = response.body().orEmpty()
            if (items.isEmpty()) break
            for (item in items) {
                val ids = item.show?.ids ?: continue
                ids.imdb?.takeIf { it.isNotBlank() }?.let { allIds.add(it) }
                ids.tmdb?.let { allIds.add("tmdb:$it") }
                ids.trakt?.let { allIds.add("trakt:$it") }
            }
            if (items.size < limit) break
            page++
        }
        return allIds
    }

    private suspend fun getWatchedMoviesSnapshot(forceRefresh: Boolean): Set<String> {
        val now = System.currentTimeMillis()
        return watchedMoviesMutex.withLock {
            val profileId = profileManager.activeProfileId.value
            val generation = refreshGeneration.get()
            val cached = watchedMoviesState.value.takeIf { it.profileId == profileId }?.byId
            val hasFreshCache = cached != null && hasLoadedWatchedMovies &&
                !watchedMoviesStale &&
                now - watchedMoviesUpdatedAtMs <= watchedMoviesCacheTtlMs
            if (!forceRefresh && hasFreshCache) {
                trace("watched-movies cache hit: size=${cached.orEmpty().size}")
                return@withLock cached.orEmpty().keys
            }
            if (!forceRefresh && now - watchedMoviesLastAttemptAtMs < watchedMoviesFetchThrottleMs) {
                trace("watched-movies fetch throttled: ${now - watchedMoviesLastAttemptAtMs}ms since last attempt")
                return@withLock cached.orEmpty().keys
            }

            watchedMoviesLastAttemptAtMs = now
            val watchedMovieItems = fetchWatchedMoviePages() ?: return@withLock cached.orEmpty().keys
            if (profileId != profileManager.activeProfileId.value || generation != refreshGeneration.get()) {
                return@withLock emptySet()
            }
            // An undated watched entry can set the watched badge but cannot retire a resume.
            val watchedMovies = movieCompletionIndex(watchedMovieItems.asSequence(), { mediaLookupKeys(it.movie?.ids) }) { item ->
                item.lastWatchedAt?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }
            }
            watchedMoviesState.value = MovieHistory(profileId, watchedMovies)
            watchedMoviesUpdatedAtMs = System.currentTimeMillis()
            hasLoadedWatchedMovies = true
            watchedMoviesStale = false
            trace("watched-movies cache refreshed: size=${watchedMovies.size}")
            watchedMovies.keys
        }
    }

    private suspend fun getWatchedShowSeedsSnapshot(forceRefresh: Boolean) {
        val now = System.currentTimeMillis()
        watchedShowSeedsMutex.withLock {
            val hasFreshCache = hasLoadedWatchedShowSeeds &&
                !watchedShowSeedsStale &&
                now - watchedShowSeedsUpdatedAtMs <= watchedMoviesCacheTtlMs
            if (!forceRefresh && hasFreshCache) {
                return@withLock
            }
            if (!forceRefresh && now - watchedShowSeedsLastAttemptAtMs < watchedMoviesFetchThrottleMs) {
                return@withLock
            }

            watchedShowSeedsLastAttemptAtMs = now
            val generation = refreshGeneration.get()
            val before = histories.value
            val items = fetchWatchedShowPages() ?: return@withLock

            // Build per-show watched episodes map from the same response.
            // Store under ALL available IDs (IMDB, TMDB, Trakt) so badge evaluation
            // matches regardless of which ID the catalog or addon uses.
            val fetched = mutableMapOf<String, ShowHistory>()
            val idLookup = mutableMapOf<String, String>()
            val siblingsMap = mutableMapOf<String, MutableSet<String>>()

            items.forEach { item ->
                val ids = item.show?.ids ?: return@forEach
                val keys = buildList {
                    ids.imdb?.takeIf { it.isNotBlank() }?.let { add(it) }
                    ids.tmdb?.let { add("tmdb:$it") }
                    ids.trakt?.let { add("trakt:$it") }
                }
                if (keys.size > 1) {
                    for (key in keys) {
                        val existing = siblingsMap[key]
                        if (existing != null) {
                            existing.clear()
                            existing.add("__ambiguous__")
                        } else {
                            siblingsMap[key] = (keys - key).toMutableSet()
                        }
                    }
                }
            }
            // Collect ambiguous IDs (shared across multiple Trakt entries).
            val ambiguousIds = siblingsMap.entries
                .filter { "__ambiguous__" in it.value }
                .map { it.key }
                .toSet()

            // Second pass: build episodes map and ID lookup, excluding ambiguous IDs
            // from keys so episodes from different anthology seasons don't get merged
            // under a shared IMDB ID.
            items.forEach { item ->
                val show = item.show ?: return@forEach
                val ids = show.ids ?: return@forEach
                val keys = buildList {
                    ids.imdb?.takeIf { it.isNotBlank() }?.let { add(it) }
                    ids.tmdb?.let { add("tmdb:$it") }
                    ids.trakt?.let { add("trakt:$it") }
                }.filter { it !in ambiguousIds }
                if (keys.isEmpty()) return@forEach
                // Resolve a Trakt-accepted path ID: prefer slug, then trakt numeric
                val traktAccepted = ids.slug?.takeIf { it.isNotBlank() }
                    ?: ids.trakt?.toString()
                if (traktAccepted != null) {
                    keys.forEach { key -> idLookup[key] = traktAccepted }
                }
                val episodes = mutableMapOf<Pair<Int, Int>, Long>()
                val repeatDates = mutableMapOf<Pair<Int, Int>, Long>()
                item.seasons.orEmpty()
                    .filter { (it.number ?: 0) > 0 }
                    .forEach { season ->
                        val seasonNumber = season.number ?: return@forEach
                        season.episodes.orEmpty()
                            .filter { (it.number ?: 0) > 0 && (it.plays ?: 1) > 0 }
                            .forEach { episode ->
                                val episodeNumber = episode.number ?: return@forEach
                                episodes[seasonNumber to episodeNumber] = parseIsoToMillis(episode.lastWatchedAt ?: item.lastWatchedAt)
                                if ((episode.plays ?: 0) > 1 && episode.lastWatchedAt != null) {
                                    repeatDates[seasonNumber to episodeNumber] = parseIsoToMillis(episode.lastWatchedAt)
                                }
                            }
                    }
                val key = normalizeContentId(ids).takeIf { it in keys } ?: keys.first()
                fetched[key] = ShowHistory(key, show.title ?: key, ids.trakt, keys.toSet(), episodes, repeatDates = repeatDates)
            }
            val aliases = fetched.values.flatMapTo(mutableSetOf()) { it.aliases }
            histories.update { current ->
                if (generation != refreshGeneration.get()) return@update current
                buildMap {
                    for ((key, remote) in fetched) {
                        val existing = current.history(key)
                        val original = before.history(key)
                        put(key, remote.copy(details = existing?.details,
                            watched = if (existing != null && existing.watched !== original?.watched) existing.watched else remote.watched))
                    }
                    for ((key, existing) in current) {
                        if (key in aliases) continue
                        if (existing.watched !== before[key]?.watched) put(key, existing)
                        else if (existing.details != null) put(key, existing.copy(watched = emptyMap()))
                    }
                }
            }
            if (generation != refreshGeneration.get()) return@withLock
            showIdToTraktPathId = idLookup
            showIdSiblingsMap = siblingsMap

            watchedShowSeedsUpdatedAtMs = System.currentTimeMillis()
            confirmedHistoryProfile = profileManager.activeProfileId.value
            hasLoadedWatchedShowSeeds = true
            watchedShowSeedsStale = false
            trace("watched-shows cache refreshed: size=${fetched.size}")
        }
    }

    private suspend fun fetchWatchedMoviePages() = readWatchedPages("movies") { auth, page ->
        traktApi.getWatched(auth, type = "movies", page = page, limit = WATCHED_PAGE_LIMIT)
    }

    private suspend fun fetchWatchedShowPages() = readWatchedPages("shows") { auth, page ->
        traktApi.getWatchedShows(auth, extended = WATCHED_SHOWS_EXTENDED, page = page, limit = WATCHED_PAGE_LIMIT)
    }

    private suspend fun <T> readWatchedPages(
        domain: String,
        request: suspend (String, Int) -> retrofit2.Response<List<T>>
    ): List<T>? = fetchTraktWatchedPages(WATCHED_MAX_PAGES) { page ->
        trace("watched-$domain fetch: requesting page=$page limit=$WATCHED_PAGE_LIMIT")
        val response = watchedPagePermits.withPermit {
            traktAuthService.executeAuthorizedRequest { auth -> request(auth, page) }
        }
        if (response?.isSuccessful != true) null else {
            response.body().orEmpty() to response.headers()["X-Pagination-Page-Count"]?.toIntOrNull()
        }
    }

    private suspend fun setMovieWatchedInCache(contentId: String, watched: Boolean) {
        val rawKey = contentId.trim()
        if (rawKey.isBlank()) return
        val keys = setOf(rawKey, canonicalLookupKey(rawKey)).filter { it.isNotBlank() }
        if (keys.isEmpty()) return
        watchedMoviesMutex.withLock {
            val profileId = profileManager.activeProfileId.value
            val updated = watchedMoviesState.value.takeIf { it.profileId == profileId }?.byId.orEmpty().toMutableMap()
            for (key in keys) {
                if (watched) updated.putIfAbsent(key, null) else updated.remove(key)
            }
            watchedMoviesState.value = MovieHistory(profileId, updated)
            watchedMoviesUpdatedAtMs = System.currentTimeMillis()
            hasLoadedWatchedMovies = true
            watchedMoviesStale = false
            trace("watched-movies cache optimistic update: watched=$watched keys=${keys.joinToString()}")
        }
    }

    private fun canonicalLookupKey(contentId: String): String {
        val parsed = parseContentIds(contentId)
        val canonical = normalizeContentId(toTraktIds(parsed))
        return if (canonical.isNotBlank()) canonical else contentId.trim()
    }

    private fun suppressKnownWatchedPlayback(snapshot: List<WatchProgress>): List<WatchProgress> {
        if (snapshot.none { it.source == WatchProgress.SOURCE_TRAKT_PLAYBACK }) return snapshot
        val watchedMovies = watchedMoviesState.value.byId.keys
        val watchedEpisodes = getWatchedShowEpisodes()
        val fullyWatchedSeries = watchedSeriesStateHolder.fullyWatchedSeriesIds.value
        return snapshot.filterNot { progress ->
            progress.source == WatchProgress.SOURCE_TRAKT_PLAYBACK &&
                isKnownWatchedPlayback(progress, watchedMovies, watchedEpisodes, fullyWatchedSeries)
        }
    }

    private fun isKnownWatchedPlayback(
        progress: WatchProgress,
        watchedMovies: Set<String>,
        watchedEpisodes: Map<String, Set<Pair<Int, Int>>>,
        fullyWatchedSeries: Set<String>
    ): Boolean {
        // A new rewatch can be only seconds long. The 2% presentation threshold
        // cannot turn positive paused playback into evidence of an old completion.
        if (progress.hasPlaybackToResume()) return false
        val keys = progressLookupKeys(progress)
        if (progress.contentType.equals("movie", ignoreCase = true)) {
            return keys.any { it in watchedMovies }
        }
        if (!progress.contentType.equals("series", ignoreCase = true) &&
            !progress.contentType.equals("tv", ignoreCase = true)
        ) {
            return false
        }
        val season = progress.season ?: return false
        val episode = progress.episode ?: return false
        val episodeKey = season to episode
        if (keys.any { it in fullyWatchedSeries } &&
            keys.any { key -> watchedEpisodes[key]?.contains(episodeKey) == true }) {
            return true
        }
        return keys.any { key -> watchedEpisodes[key]?.contains(episodeKey) == true }
    }

    private fun progressLookupKeys(progress: WatchProgress): Set<String> {
        val direct = linkedSetOf<String>()
        progress.contentId.trim().takeIf { it.isNotBlank() }?.let { contentId ->
            direct.add(contentId)
            direct.add(canonicalLookupKey(contentId))
        }
        if (progress.contentType.equals("movie", ignoreCase = true)) {
            progress.traktMovieId?.let { direct.add("trakt:$it") }
            progress.videoId.trim().takeIf { it.isNotBlank() }?.let { videoId ->
                direct.add(videoId)
                direct.add(canonicalLookupKey(videoId))
            }
        } else {
            progress.traktShowId?.let { direct.add("trakt:$it") }
        }
        val expanded = linkedSetOf<String>()
        direct.forEach { key ->
            expanded.add(key)
            val siblings = showIdSiblingsMap[key].orEmpty()
            if ("__ambiguous__" !in siblings) {
                expanded.addAll(siblings)
            }
        }
        return expanded.filterTo(linkedSetOf()) { it.isNotBlank() }
    }

    /**
     * Resolves a content ID to a format accepted by Trakt path endpoints.
     * Trakt path segments accept: IMDB ID, Trakt numeric ID, or Trakt slug.
     * They do NOT accept tmdb:X format. When the content ID is tmdb-only,
     * we use /search/tmdb/{id} to resolve it to a Trakt slug.
     */
    private suspend fun resolveToTraktAcceptedId(contentId: String): String {
        val parsed = parseContentIds(contentId)
        // IMDB ID - accepted directly
        if (!parsed.imdb.isNullOrBlank()) return parsed.imdb
        // Trakt numeric ID - accepted directly
        if (parsed.trakt != null) return parsed.trakt.toString()
        // TMDB ID - need to resolve
        if (parsed.tmdb != null) {
            // 1) Check local watched shows cache (instant, no network)
            val fromWatchedShows = showIdToTraktPathId["tmdb:${parsed.tmdb}"]
            if (fromWatchedShows != null) return fromWatchedShows
            // 2) Try TMDB → IMDB lookup (cached, may hit network on first call)
            try {
                val imdbFromTmdb = tmdbService.tmdbToImdb(parsed.tmdb, "series")
                    ?: tmdbService.tmdbToImdb(parsed.tmdb, "movie")
                if (!imdbFromTmdb.isNullOrBlank()) return imdbFromTmdb
            } catch (_: Exception) { }
            // 3) Try Trakt search API (network call)
            try {
                val response = traktAuthService.executeAuthorizedRequest { authHeader ->
                    traktApi.searchById(
                        authorization = authHeader,
                        idType = "tmdb",
                        id = parsed.tmdb.toString(),
                        type = "show"
                    )
                }
                val result = response?.body()?.firstOrNull()
                val slug = result?.show?.ids?.slug?.takeIf { it.isNotBlank() }
                val traktId = result?.show?.ids?.trakt
                val imdbId = result?.show?.ids?.imdb?.takeIf { it.isNotBlank() }
                val resolved = imdbId ?: slug ?: traktId?.toString()
                if (resolved != null) return resolved
            } catch (_: Exception) { }
            // Last resort - try tmdb:X anyway
            return "tmdb:${parsed.tmdb}"
        }
        return contentId
    }

    private fun buildLightweightEpisodeVideoId(contentId: String, season: Int, episode: Int): String {
        return "$contentId:$season:$episode"
    }

    private fun mediaLookupKeys(ids: TraktIdsDto?): List<String> {
        if (ids == null) return emptyList()
        return buildList {
            ids.imdb?.takeIf { it.isNotBlank() }?.let { add(it) }
            ids.tmdb?.let { add("tmdb:$it") }
            ids.trakt?.let { add("trakt:$it") }
            ids.slug?.takeIf { it.isNotBlank() }?.let { add(it) }
        }
    }

    private suspend fun fetchAllProgressSnapshot(force: Boolean = false): List<WatchProgress> {
        val playbackStartAt = recentWatchWindowMs()?.let { windowMs ->
            toTraktUtcDateTime(System.currentTimeMillis() - windowMs)
        }

        val (recentCompletedEpisodes, inProgressMovies, inProgressEpisodes) = supervisorScope {
            val historyDeferred = async { fetchRecentEpisodeHistorySnapshot() }
            val moviesDeferred = async {
                val playback = getPlayback("movies", force = force, startAt = playbackStartAt)
                    ?: return@async null
                playback.map { item -> async {
                    try {
                        mappingSemaphore.withPermit { mapPlaybackMovie(item) }
                    } catch (_: Exception) { null }
                } }
                    .awaitAll()
                    .filterNotNull()
            }
            val episodesDeferred = async {
                val playback = getPlayback("episodes", force = force, startAt = playbackStartAt)
                    ?: return@async null
                
                playback.map { item ->
                    async {
                        try {
                            mappingSemaphore.withPermit { mapPlaybackEpisode(item, applyAddonRemap = true) }
                        } catch (_: Exception) { null }
                    }
                }.awaitAll().filterNotNull()
            }
            val history = try { historyDeferred.await() } catch (_: Exception) { null }
            val movies = try { moviesDeferred.await() } catch (_: Exception) { null }
            val episodes = try { episodesDeferred.await() } catch (_: Exception) { null }
            Triple(history, movies, episodes)
        }
        // A partial snapshot would drop items from Continue Watching, so fail the whole fetch.
        if (recentCompletedEpisodes == null || inProgressMovies == null || inProgressEpisodes == null) {
            throw IOException("Trakt progress fetch failed")
        }

        inProgressEpisodes.take(5).forEach { p ->
        }
        recentCompletedEpisodes.take(5).forEach { p ->
        }

        val mergedByKey = linkedMapOf<String, WatchProgress>()

        // Completed episodes first (from history).
        recentCompletedEpisodes
            .sortedByDescending { it.lastWatched }
            .forEach { progress ->
                mergedByKey[progressKey(progress)] = progress
            }

        // In-progress items override completed entries for the same episode.
        // This ensures that a partially-watched episode shows as "Resume"
        // rather than "Next Up" even if it also appears in watched history
        // (e.g. user rewatching, or scrobble/stop saved playback progress
        // after the history entry was created).
        (inProgressMovies + inProgressEpisodes)
            .sortedByDescending { it.lastWatched }
            .forEach { progress ->
                val key = progressKey(progress)
                val existing = mergedByKey[key]
                val shouldUsePlayback = existing == null ||
                    (progress.hasPlaybackToResume() && progress.lastWatched >= existing.lastWatched - 1_000L)
                if (shouldUsePlayback) {
                    mergedByKey[key] = progress
                }
            }

        val completedEpisodeKeys = recentCompletedEpisodes
            .filter { it.season != null && it.episode != null }
            .map { "${it.contentId}_s${it.season}e${it.episode}" }
            .toSet()
        // Remove playback entries that are completed (not in-progress) and
        // already covered by a history entry — avoids duplicates.
        mergedByKey.entries.removeAll { (key, progress) ->
            progress.source == WatchProgress.SOURCE_TRAKT_PLAYBACK &&
                !progress.hasPlaybackToResume() &&
                progress.season != null && progress.episode != null &&
                "${progress.contentId}_s${progress.season}e${progress.episode}" in completedEpisodeKeys
        }

        val finalSnapshot = mergedByKey.values.sortedByDescending { it.lastWatched }
        return finalSnapshot
    }

    private suspend fun fetchRecentEpisodeHistorySnapshot(): List<WatchProgress>? {
        val cutoffMs = recentWatchWindowMs()?.let { windowMs ->
            System.currentTimeMillis() - windowMs
        }
        val results = linkedMapOf<String, WatchProgress>()
        var page = 1
        val pageLimit = 1000
        val maxPages = if (isAllHistoryWindow()) 20 else 5

        while (page <= maxPages) {
            val response = traktAuthService.executeAuthorizedRequest { authHeader ->
                traktApi.getEpisodeHistory(
                    authorization = authHeader,
                    page = page,
                    limit = pageLimit,
                    startAt = cutoffMs?.let(::toTraktUtcDateTime)
                )
            } ?: return null

            if (!response.isSuccessful) return null
            val items = response.body().orEmpty()
            if (items.isEmpty()) break

            // Filter items first (cheap), then map in parallel (expensive).
            var shouldStop = false
            val candidateItems = mutableListOf<TraktUserEpisodeHistoryItemDto>()
            for (item in items) {
                val contentId = normalizeContentId(item.show?.ids)
                if (contentId.isBlank()) continue
                if (results.containsKey(contentId)) continue

                val itemLastWatched = parseIsoToMillis(item.watchedAt)
                if (cutoffMs != null && itemLastWatched < cutoffMs) {
                    shouldStop = true
                    continue
                }

                candidateItems.add(item)
                if (results.size + candidateItems.size >= maxRecentEpisodeHistoryEntries) {
                    shouldStop = true
                    break
                }
            }

            // Pre-fetch addon episode data for all unique shows so the mapping
            // phase hits warm caches instead of waiting on per-show network calls.
            if (candidateItems.isNotEmpty()) {
                val uniqueShowIds = traktHistoryMappingPrefetchIds(
                    candidateItems.map { normalizeContentId(it.show?.ids) },
                    watchedSeriesStateHolder.fullyWatchedSeriesIds.value
                )
                traktEpisodeMappingService.prefetchAddonEpisodes(uniqueShowIds, concurrency = MAPPING_CONCURRENCY)

                // Map candidates in parallel to speed up videoId resolution.
                val mapped = supervisorScope {
                    candidateItems.map { item ->
                        async {
                            try {
                                mappingSemaphore.withPermit {
                                    mapEpisodeHistoryItem(item, applyAddonRemap = true)
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { null }
                        }
                    }.awaitAll()
                }
                mapped.filterNotNull().forEach { progress ->
                    results.putIfAbsent(progress.contentId, progress)
                }
            }

            val pageCount = response.headers()["X-Pagination-Page-Count"]?.toIntOrNull()
            if (items.size < pageLimit || shouldStop || (pageCount != null && page >= pageCount)) break
            page += 1
        }

        return results.values.toList()
    }

    private suspend fun mapEpisodeHistoryItem(
        item: TraktUserEpisodeHistoryItemDto,
        applyAddonRemap: Boolean
    ): WatchProgress? {
        val show = item.show ?: return null
        val episode = item.episode ?: return null
        val season = episode.season ?: return null
        val number = episode.number ?: return null

        val contentId = normalizeContentId(show.ids)
        if (contentId.isBlank()) return null

        val lastWatched = parseIsoToMillis(item.watchedAt)
        // Skip expensive addon remap for fully watched series — they won't appear in Continue Watching.
        val isFullyWatched = contentId in watchedSeriesStateHolder.fullyWatchedSeriesIds.value
        val resolvedEpisode = if (applyAddonRemap && !isFullyWatched) {
            resolveAddonEpisodeProgress(
                contentId = contentId,
                season = season,
                episode = number,
                episodeTitle = episode.title
            )
        } else {
            null
        }
        val resolvedSeason = resolvedEpisode?.season ?: season
        val resolvedNumber = resolvedEpisode?.episode ?: number
        val videoId = resolveEpisodeVideoId(contentId, resolvedSeason, resolvedNumber)

        return WatchProgress(
            contentId = contentId,
            contentType = "series",
            name = show.title ?: contentId,
            poster = null,
            backdrop = null,
            logo = null,
            videoId = videoId,
            season = resolvedSeason,
            episode = resolvedNumber,
            episodeTitle = resolvedEpisode?.title ?: episode.title,
            position = 1L,
            duration = 1L,
            lastWatched = lastWatched,
            progressPercent = 100f,
            source = WatchProgress.SOURCE_TRAKT_HISTORY,
            traktHistoryEpisode = com.nuvio.tv.domain.model.EpisodeCoordinates(season, number),
            traktShowId = show.ids?.trakt,
            tvdbEpisodeId = episode.ids?.tvdb?.toLong(),
            traktEpisodeId = episode.ids?.trakt
        )
    }

    private suspend fun fetchEpisodeProgressSnapshot(
        contentId: String
    ): EpisodeProgressFetchResult {
        val pathId = resolveToTraktAcceptedId(contentId)
        val watched = mutableMapOf<Pair<Int, Int>, Long>()
        val addon = mutableMapOf<Pair<Int, Int>, EpisodeMappingEntry>()
        var airedEpisodes = emptyList<Pair<Int, Int>>()
        var hasCompletedSnapshot = false

        val response = traktAuthService.executeAuthorizedRequest { authHeader ->
            traktApi.getShowProgressWatched(
                authorization = authHeader,
                id = pathId
            )
        }

        if (response?.isSuccessful == true) {
            hasCompletedSnapshot = true
            val responseBody = response.body()
            val seasons = responseBody?.seasons.orEmpty()
            airedEpisodes = seasons
                .asSequence()
                .filter { (it.number ?: 0) > 0 }
                .sortedBy { it.number }
                .flatMap { season ->
                    val seasonNumber = season.number ?: return@flatMap emptySequence()
                    season.episodes.orEmpty().asSequence()
                        .mapNotNull { episode ->
                            val episodeNumber = episode.number ?: return@mapNotNull null
                            seasonNumber to episodeNumber
                        }
                }
                .toList()
            for (season in seasons) {
                val s = season.number ?: continue
                for (episode in season.episodes.orEmpty()) {
                    val e = episode.number ?: continue
                    if (episode.completed != true) continue
                    watched[s to e] = parseIsoToMillis(episode.lastWatchedAt)
                    resolveAddonEpisodeProgress(contentId, s, e, null)?.let { addon[s to e] = it }
                }
            }
        }
        val playback = getPlayback(type = "episodes").orEmpty().mapNotNull { row ->
            val raw = mapPlaybackEpisode(row, applyAddonRemap = false) ?: return@mapNotNull null
            if (raw.contentId != contentId) return@mapNotNull null
            raw to (mapPlaybackEpisode(row, applyAddonRemap = true) ?: raw)
        }
        return EpisodeProgressFetchResult(watched.takeIf { hasCompletedSnapshot },
            EpisodeDetails(airedEpisodes, addon, playback, System.currentTimeMillis(),
                episodeProgressActivityVersion.get(), hasCompletedSnapshot))
    }

    /** Returns null when the request failed, so callers can tell a failure from no playback. */
    private suspend fun getPlayback(
        type: String,
        force: Boolean = false,
        startAt: String? = null,
        endAt: String? = null
    ): List<TraktPlaybackItemDto>? {
        val now = System.currentTimeMillis()
        val profile = profileManager.activeProfileId.value
        val generation = refreshGeneration.get()
        if (startAt == null && endAt == null) {
            cacheMutex.withLock {
                val cache = when (type) {
                    "movies" -> cachedMoviesPlayback
                    "episodes" -> cachedEpisodesPlayback
                    else -> null
                }
                if (!force && cache != null && now - cache.updatedAtMs <= playbackCacheTtlMs) {
                    return cache.value
                }
            }
        }

        val response = traktAuthService.executeAuthorizedRequest { authHeader ->
            traktApi.getPlayback(
                authorization = authHeader,
                type = type,
                startAt = startAt,
                endAt = endAt
            )
        } ?: return null
        if (!response.isSuccessful) return null

        val value = response.body() ?: return null
        if (type == "episodes" && endAt == null && generation == refreshGeneration.get() && profileManager.activeProfileId.value == profile) {
            val pages = response.headers()["X-Pagination-Page-Count"]?.toIntOrNull()
            val since = exactWatchTime(startAt) ?: 0L
            val incomingIds = value.mapNotNullTo(hashSetOf()) { it.id }
            nativeEpisodePlayback.update { previous ->
                val outsideWindow = previous?.takeIf { it.profile == profile }?.rows.orEmpty()
                    .filter { startAt != null && it.id !in incomingIds && parseIsoToMillis(it.pausedAt) < since }
                NativeEpisodePlayback(profile, value + outsideWindow)
            }
            confirmedPlayback = if ((pages == 1 || value.isEmpty()) && (startAt == null || since > 0) && value.all { it.id != null })
                PlaybackWindow(profile, since, now, value.mapTo(mutableSetOf()) { requireNotNull(it.id) }) else null
        }
        if (startAt == null && endAt == null && generation == refreshGeneration.get() && profileManager.activeProfileId.value == profile) {
            cacheMutex.withLock {
                val timed = TimedCache(value = value, updatedAtMs = now)
                when (type) {
                    "movies" -> cachedMoviesPlayback = timed
                    "episodes" -> cachedEpisodesPlayback = timed
                }
            }
        }
        return value
    }

    private fun exactWatchTime(timestamp: String?): Long? = timestamp?.let {
        runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull()
    }

    private suspend fun mapPlaybackMovie(item: TraktPlaybackItemDto): WatchProgress? {
        val movie = item.movie ?: return null
        val contentId = normalizeContentId(movie.ids)
        if (contentId.isBlank()) return null

        return WatchProgress(
            contentId = contentId,
            contentType = "movie",
            name = movie.title ?: contentId,
            poster = null,
            backdrop = null,
            logo = null,
            videoId = contentId,
            season = null,
            episode = null,
            episodeTitle = null,
            position = 0L,
            duration = 0L,
            lastWatched = parseIsoToMillis(item.pausedAt),
            progressPercent = item.progress?.coerceIn(0f, 100f),
            source = WatchProgress.SOURCE_TRAKT_PLAYBACK,
            traktPlaybackId = item.id,
            traktMovieId = movie.ids?.trakt
        )
    }

    private suspend fun mapPlaybackEpisode(
        item: TraktPlaybackItemDto,
        applyAddonRemap: Boolean
    ): WatchProgress? {
        val show = item.show ?: return null
        val episode = item.episode ?: return null
        val season = episode.season ?: return null
        val number = episode.number ?: return null

        val contentId = normalizeContentId(show.ids)
        if (contentId.isBlank()) return null
        // Skip expensive addon remap for fully watched series — they won't appear in Continue Watching.
        val isFullyWatched = contentId in watchedSeriesStateHolder.fullyWatchedSeriesIds.value
        val resolvedEpisode = if (applyAddonRemap && !isFullyWatched) {
            resolveAddonEpisodeProgress(
                contentId = contentId,
                season = season,
                episode = number,
                episodeTitle = episode.title
            )
        } else {
            null
        }
        val resolvedSeason = resolvedEpisode?.season ?: season
        val resolvedNumber = resolvedEpisode?.episode ?: number
        val videoId = resolveEpisodeVideoId(contentId, resolvedSeason, resolvedNumber)

        return WatchProgress(
            contentId = contentId,
            contentType = "series",
            name = show.title ?: contentId,
            poster = null,
            backdrop = null,
            logo = null,
            videoId = videoId,
            season = resolvedSeason,
            episode = resolvedNumber,
            episodeTitle = resolvedEpisode?.title ?: episode.title,
            position = 0L,
            duration = 0L,
            lastWatched = parseIsoToMillis(item.pausedAt),
            progressPercent = item.progress?.coerceIn(0f, 100f),
            source = WatchProgress.SOURCE_TRAKT_PLAYBACK,
            traktPlaybackId = item.id,
            traktShowId = show.ids?.trakt,
            tvdbEpisodeId = episode.ids?.tvdb?.toLong(),
            traktEpisodeId = episode.ids?.trakt
        )
    }

    internal suspend fun remapEpisodeSeedToAddon(
        contentId: String,
        contentType: String,
        season: Int,
        episode: Int,
        episodeTitle: String?
    ): EpisodeMappingEntry? {
        return resolveAddonEpisodeProgress(contentId, season, episode, episodeTitle)
    }

    private suspend fun resolveAddonEpisodeProgress(
        contentId: String,
        season: Int,
        episode: Int,
        episodeTitle: String?
    ): EpisodeMappingEntry? {
        return try {
            traktEpisodeMappingService.resolveAddonEpisodeMapping(
                contentId = contentId,
                contentType = "series",
                season = season,
                episode = episode,
                episodeTitle = episodeTitle
            )
        } catch (error: Exception) {
            Log.w(
                TAG,
                "resolveAddonEpisodeProgress failed for $contentId s=$season e=$episode",
                error
            )
            null
        }
    }

    private fun resolveEpisodeVideoId(
        contentId: String,
        season: Int,
        episode: Int
    ): String = "$contentId:$season:$episode"

    private fun progressKey(progress: WatchProgress): String {
        return if (progress.season != null && progress.episode != null) {
            "${progress.contentId}_s${progress.season}e${progress.episode}"
        } else {
            progress.contentId
        }
    }

    private fun hasSuccessfulHistoryAdd(body: TraktHistoryAddResponseDto?): Boolean {
        val added = body?.added ?: return false
        val addedCount = (added.movies ?: 0) +
            (added.episodes ?: 0) +
            (added.shows ?: 0) +
            (added.seasons ?: 0)
        return addedCount > 0
    }

    private fun hasHistoryAddNotFound(body: TraktHistoryAddResponseDto?): Boolean {
        val notFound = body?.notFound ?: return false
        return !notFound.movies.isNullOrEmpty() ||
            !notFound.shows.isNullOrEmpty() ||
            !notFound.seasons.isNullOrEmpty() ||
            !notFound.episodes.isNullOrEmpty()
    }

    /**
     * Mark multiple episodes as watched on Trakt in a single API call.
     * Groups episodes by show and sends one POST /sync/history request.
     */
    suspend fun markSeasonWatchedBatch(progressList: List<WatchProgress>, watchedAtMillis: Long? = null, nativeNumbering: Boolean = false) {
        val progressList = if (watchedAtMillis == null) progressList else progressList.map { it.copy(lastWatched = watchedAtMillis) }
        if (progressList.isEmpty()) return
        val first = progressList.first()
        val ids = resolveHistoryIds(first)
        if (!ids.hasAnyId()) {
            Log.w(TAG, "markSeasonWatchedBatch: no valid Trakt IDs for ${first.contentId}")
            return
        }
        val episodesBySeason = progressList
            .filter { it.season != null && it.episode != null }
            .groupBy { it.season!! }
            .mapValues { (_, episodes) ->
                episodes.map { ep ->
                    TraktHistoryEpisodeAddDto(
                        number = ep.episode,
                        watchedAt = toTraktUtcDateTime(ep.lastWatched)
                    )
                }
            }
        val body = TraktHistoryAddRequestDto(
            shows = listOf(
                TraktHistoryShowAddDto(
                    title = first.name.takeIf { it.isNotBlank() },
                    year = null,
                    ids = ids,
                    seasons = episodesBySeason.map { (seasonNumber, episodes) ->
                        TraktHistorySeasonAddDto(
                            number = seasonNumber,
                            episodes = episodes
                        )
                    }
                )
            )
        )
        val response = traktAuthService.executeAuthorizedWriteRequest { authHeader ->
            traktApi.addHistory(authHeader, body)
        }
        val responseBody = response?.body()
        if (response?.isSuccessful != true) {
            throw IllegalStateException("Trakt batch mark watched failed (${response?.code()})")
        }

        // If Trakt reported "not found" episodes, retry with remapped numbering.
        val notFoundEpisodes = responseBody?.notFound?.episodes.orEmpty()
        val notFoundShows = responseBody?.notFound?.shows.orEmpty()
        val notFoundSeasons = responseBody?.notFound?.seasons.orEmpty()
        val hasNotFound = notFoundEpisodes.isNotEmpty() || notFoundShows.isNotEmpty() || notFoundSeasons.isNotEmpty()
        val addedEpisodes = responseBody?.added?.episodes ?: 0
        val nothingAdded = addedEpisodes == 0 && progressList.isNotEmpty()
        var committed = if (!hasNotFound && addedEpisodes == progressList.size) progressList else emptyList()
        if (!nativeNumbering && (hasNotFound || nothingAdded)) {
            val remappedList = progressList.mapNotNull { progress ->
                if (progress.traktEpisodeId != null) return@mapNotNull null
                val season = progress.season ?: return@mapNotNull null
                val episode = progress.episode ?: return@mapNotNull null
                val remapped = traktEpisodeMappingService.resolveEpisodeMapping(
                    contentId = progress.contentId,
                    contentType = progress.contentType,
                    videoId = progress.videoId,
                    season = season,
                    episode = episode
                ) ?: return@mapNotNull null
                if (remapped.season == season && remapped.episode == episode) return@mapNotNull null
                progress.copy(season = remapped.season, episode = remapped.episode)
            }
            if (remappedList.isNotEmpty()) {
                val remappedBySeason = remappedList
                    .groupBy { it.season!! }
                    .mapValues { (_, episodes) ->
                        episodes.map { ep ->
                            TraktHistoryEpisodeAddDto(
                                number = ep.episode,
                                watchedAt = toTraktUtcDateTime(ep.lastWatched)
                            )
                        }
                    }
                val remappedBody = TraktHistoryAddRequestDto(
                    shows = listOf(
                        TraktHistoryShowAddDto(
                            title = first.name.takeIf { it.isNotBlank() },
                            year = null,
                            ids = ids,
                            seasons = remappedBySeason.map { (seasonNumber, episodes) ->
                                TraktHistorySeasonAddDto(
                                    number = seasonNumber,
                                    episodes = episodes
                                )
                            }
                        )
                    )
                )
                val retryResponse = traktAuthService.executeAuthorizedWriteRequest { authHeader ->
                    traktApi.addHistory(authHeader, remappedBody)
                }
                if (retryResponse?.body()?.added?.episodes == remappedList.size) committed = remappedList
            }
        }
        if (committed.isNotEmpty()) commitHistory(first.contentId, committed.associate {
            (it.season!! to it.episode!!) to it.lastWatched
        }, title = first.name)
        watchedShowSeedsStale = true
        refreshNow()
    }

    /**
     * Remove multiple episodes from Trakt history in a single API call.
     */
    suspend fun removeSeasonFromHistoryBatch(
        contentId: String,
        episodes: List<Pair<Int, Int>>,
        mappingResolved: Boolean = false
    ) {
        if (episodes.isEmpty()) return
        val ids = toTraktIds(parseContentIds(contentId))
        if (!ids.hasAnyId()) {
            Log.w(TAG, "removeSeasonFromHistoryBatch: no valid Trakt IDs for $contentId")
            return
        }
        val episodesBySeason = episodes.groupBy { it.first }
        val body = TraktHistoryRemoveRequestDto(
            shows = listOf(
                TraktHistoryShowRemoveDto(
                    ids = ids,
                    seasons = episodesBySeason.map { (seasonNumber, eps) ->
                        TraktHistorySeasonRemoveDto(
                            number = seasonNumber,
                            episodes = eps.map { (_, episodeNumber) ->
                                TraktHistoryEpisodeRemoveDto(number = episodeNumber)
                            }
                        )
                    }
                )
            )
        )
        val response = traktAuthService.executeAuthorizedWriteRequest { authHeader ->
            traktApi.removeHistory(authHeader, body)
        }
        val deleted = response?.body()?.deleted?.episodes ?: 0
        var removed = if (deleted == episodes.distinct().size) episodes.toSet() else emptySet()

        // If nothing was deleted, retry with remapped numbering (anime case)
        if (!mappingResolved && deleted == 0 && episodes.isNotEmpty()) {
            val remappedEpisodes = episodes.mapNotNull { (season, episode) ->
                val remapped = traktEpisodeMappingService.resolveEpisodeMapping(
                    contentId = contentId,
                    contentType = "series",
                    videoId = null,
                    season = season,
                    episode = episode
                ) ?: return@mapNotNull null
                if (remapped.season == season && remapped.episode == episode) return@mapNotNull null
                remapped.season to remapped.episode
            }
            if (remappedEpisodes.isNotEmpty()) {
                val remappedBySeason = remappedEpisodes.groupBy { it.first }
                val remappedBody = TraktHistoryRemoveRequestDto(
                    shows = listOf(
                        TraktHistoryShowRemoveDto(
                            ids = ids,
                            seasons = remappedBySeason.map { (seasonNumber, eps) ->
                                TraktHistorySeasonRemoveDto(
                                    number = seasonNumber,
                                    episodes = eps.map { (_, episodeNumber) ->
                                        TraktHistoryEpisodeRemoveDto(number = episodeNumber)
                                    }
                                )
                            }
                        )
                    )
                )
                val retryResponse = traktAuthService.executeAuthorizedWriteRequest { authHeader ->
                    traktApi.removeHistory(authHeader, remappedBody)
                }
                if (retryResponse?.body()?.deleted?.episodes == remappedEpisodes.distinct().size) removed = remappedEpisodes.toSet()
            }
        }
        if (removed.isNotEmpty()) commitHistory(contentId, removed = removed)
        watchedShowSeedsStale = true
        refreshNow()
    }

    private suspend fun buildHistoryAddRequest(
        progress: WatchProgress,
        title: String?,
        year: Int?
    ): TraktHistoryAddRequestDto? {
        val ids = resolveHistoryIds(progress)
        Log.d(TAG, "buildHistoryAddRequest: resolvedIds=$ids contentId=${progress.contentId} videoId=${progress.videoId}")
        if (!ids.hasAnyId()) return null
        val watchedAt = toTraktUtcDateTime(progress.lastWatched)

        val normalizedType = progress.contentType.lowercase()
        val isEpisode = normalizedType in listOf("series", "tv") &&
            progress.season != null && progress.episode != null

        return if (isEpisode) {
            TraktHistoryAddRequestDto(
                shows = listOf(
                    TraktHistoryShowAddDto(
                        title = title,
                        year = year,
                        ids = ids,
                        seasons = listOf(
                            TraktHistorySeasonAddDto(
                                number = progress.season,
                                episodes = listOf(
                                    TraktHistoryEpisodeAddDto(
                                        number = progress.episode,
                                        watchedAt = watchedAt
                                    )
                                )
                            )
                        )
                    )
                )
            )
        } else {
            TraktHistoryAddRequestDto(
                movies = listOf(
                    TraktHistoryMovieAddDto(
                        title = title,
                        year = year,
                        ids = ids,
                        watchedAt = watchedAt
                    )
                )
            )
        }
    }

    private suspend fun resolveHistoryIds(progress: WatchProgress): TraktIdsDto {
        val contentIds = enrichWithImdb(toTraktIds(parseContentIds(progress.contentId)), progress.contentType)
        if (contentIds.hasAnyId()) return contentIds

        val videoIds = enrichWithImdb(toTraktIds(parseContentIds(progress.videoId)), progress.contentType)
        if (videoIds.hasAnyId()) return videoIds

        return contentIds
    }

    // Trakt reliably finds shows/movies by IMDB ID; TMDB links are community-contributed
    // and often missing for anime. Resolve TMDB → IMDB before sending history requests
    // so Trakt can match the content even when the TMDB link isn't set up in its DB.
    private suspend fun enrichWithImdb(ids: TraktIdsDto, contentType: String): TraktIdsDto {
        if (ids.tmdb == null || !ids.imdb.isNullOrBlank()) return ids
        val imdb = tmdbService.tmdbToImdb(ids.tmdb, contentType) ?: return ids
        return ids.copy(imdb = imdb)
    }

    private suspend fun attemptEpisodeRemapHistoryAdd(
        progress: WatchProgress,
        title: String?,
        year: Int?
    ): EpisodeHistoryAddAttempt? = runCatching {
        val remapped = resolveCanonicalEpisodeMapping(progress) ?: return@runCatching null
        val currentSeason = progress.season
        val currentEpisode = progress.episode
        if (currentSeason == remapped.season && currentEpisode == remapped.episode) {
            return@runCatching null
        }

        trace(
            "markAsWatched: retrying with remapped episode " +
                "from s=$currentSeason e=$currentEpisode to s=${remapped.season} e=${remapped.episode}"
        )

        val remappedBody = buildHistoryAddRequest(
            progress = progress.copy(
                season = remapped.season,
                episode = remapped.episode
            ),
            title = title,
            year = year
        ) ?: return@runCatching null

        val retryResponse = traktAuthService.executeAuthorizedWriteRequest { authHeader ->
            traktApi.addHistory(authHeader, remappedBody)
        } ?: return@runCatching null

        val retryBody = retryResponse.body()
        Log.d(
            TAG,
            "markAsWatched REMAP RESPONSE: code=${retryResponse.code()} " +
                "added=[movies=${retryBody?.added?.movies} episodes=${retryBody?.added?.episodes} " +
                "shows=${retryBody?.added?.shows} seasons=${retryBody?.added?.seasons}] " +
                "notFound=[movies=${retryBody?.notFound?.movies?.map { it.ids }} " +
                "shows=${retryBody?.notFound?.shows?.map { it.ids }} " +
                "episodes=${retryBody?.notFound?.episodes?.map { "s=${it.season} e=${it.number} ids=${it.ids}" }}]"
        )
        EpisodeHistoryAddAttempt(
            response = retryResponse,
            remappedEpisode = remapped
        )
    }.getOrElse { error ->
        Log.w(TAG, "markAsWatched: episode remap fallback failed", error)
        null
    }

    private suspend fun resolveCanonicalEpisodeMapping(
        progress: WatchProgress
    ): EpisodeMappingEntry? {
        if (progress.traktEpisodeId != null) return null
        return traktEpisodeMappingService.resolveEpisodeMapping(
            contentId = progress.contentId,
            contentType = progress.contentType,
            videoId = progress.videoId,
            season = progress.season,
            episode = progress.episode,
            episodeTitle = progress.episodeTitle
        )
    }

    private fun isSeriesEpisodeProgress(progress: WatchProgress): Boolean {
        val normalizedType = progress.contentType.lowercase()
        return normalizedType in listOf("series", "tv") &&
            progress.season != null &&
            progress.episode != null
    }

    private fun toTraktUtcDateTime(lastWatchedMs: Long): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return formatter.format(Date(lastWatchedMs))
    }

    private fun enrichWithMetadata(
        progress: WatchProgress,
        metadataMap: Map<String, ContentMetadata>
    ): WatchProgress {
        val metadata = metadataMap[progress.contentId] ?: return progress
        val episodeMeta = if (progress.season != null && progress.episode != null) {
            metadata.episodes[progress.season to progress.episode]
        } else {
            null
        }
        val shouldOverrideName = progress.name.isBlank() || progress.name == progress.contentId
        val backdrop = progress.backdrop
            ?: metadata.backdrop
            ?: episodeMeta?.thumbnail

        val episodeRuntimeMs = episodeMeta?.runtimeMs ?: 0L
        val runtimeMs = episodeRuntimeMs.takeIf { it > 0 } ?: metadata.runtimeMs

        return progress.copy(
            name = if (shouldOverrideName) metadata.name ?: progress.name else progress.name,
            poster = progress.poster ?: metadata.poster,
            backdrop = backdrop,
            logo = progress.logo ?: metadata.logo,
            episodeTitle = progress.episodeTitle ?: episodeMeta?.title,
            // Addon metadata is authoritative for runtime; prefer it over stored duration so
            // stale cached values (e.g. from before runtime hydration was added) are overwritten.
            duration = if (runtimeMs > 0) runtimeMs
                       else if (progress.duration > 0) progress.duration
                       else progress.duration
        )
    }

    private fun reconcileOptimistic(remote: List<WatchProgress>) {
        val remoteByKey = remote.associateBy { progressKey(it) }
        val now = System.currentTimeMillis()
        optimisticProgress.update { current ->
            current.filter { (key, entry) ->
                if (entry.expiresAtMs <= now) return@filter false
                val remoteProgress = remoteByKey[key] ?: return@filter true
                val closeEnough = abs(remoteProgress.progressPercentage - entry.progress.progressPercentage) <= 0.03f
                val remoteNewer = remoteProgress.lastWatched >= entry.progress.lastWatched - 1_000L
                !(closeEnough && remoteNewer)
            }
        }
    }

    private fun requestFastSync() {
        val now = System.currentTimeMillis()
        if (now - lastFastSyncRequestMs < fastSyncThrottleMs) return
        lastFastSyncRequestMs = now
        forceRefreshUntilMs = now + forceRefreshWindowMs
        refreshSignals.tryEmit(Unit)
    }

    private fun remainingMetadataWarmupDelayMs(): Long {
        val elapsed = SystemClock.elapsedRealtime() - serviceStartedAtMs
        return (initialMetadataHydrationDelayMs - elapsed).coerceAtLeast(0L)
    }

    private fun shouldDelayMetadataHydration(): Boolean {
        val remainingDelayMs = remainingMetadataWarmupDelayMs()
        if (remainingDelayMs <= 0L) return false
        if (metadataWarmupScheduled) return true
        metadataWarmupScheduled = true
        scope.launch {
            delay(remainingDelayMs)
            metadataWarmupScheduled = false
            hydrateMetadata(remoteProgress.value)
        }
        return true
    }

    private fun hydrateMetadata(progressList: List<WatchProgress>) {
        if (progressList.isEmpty()) return
        if (shouldDelayMetadataHydration()) return
        val sorted = progressList.sortedByDescending { it.lastWatched }
        val uniqueByContent = linkedMapOf<String, WatchProgress>()
        sorted.forEach { progress ->
            if (uniqueByContent.size < metadataHydrationLimit) {
                uniqueByContent.putIfAbsent(progress.contentId, progress)
            }
        }

        // Drop episode artwork and runtimes outside the current continue-watching window.
        // Watched dates, pending writes and provider history are independent of this projection.
        metadataState.update { current -> current.filterKeys { it in uniqueByContent } }
        uniqueByContent.values.forEach { progress ->
            val contentId = progress.contentId
            if (contentId.isBlank()) return@forEach
            // Only skip if we already have a metadata entry with runtime populated.
            // Entries with runtimeMs == 0 are stale (fetched before runtime support) and must be re-fetched.
            val cached = metadataState.value[contentId]
            if (cached != null && (cached.runtimeMs > 0 || cached.episodes.values.any { it.runtimeMs > 0 })) return@forEach

            scope.launch {
                val shouldFetch = metadataMutex.withLock {
                    val lockedCached = metadataState.value[contentId]
                    if (lockedCached != null && (lockedCached.runtimeMs > 0 || lockedCached.episodes.values.any { it.runtimeMs > 0 })) return@withLock false
                    if (inFlightMetadataKeys.contains(contentId)) return@withLock false
                    inFlightMetadataKeys.add(contentId)
                    true
                }
                if (!shouldFetch) return@launch

                try {
                    metadataFetchSemaphore.withPermit {
                        val metadata = fetchContentMetadata(
                            contentId = contentId,
                            contentType = progress.contentType
                        ) ?: return@launch
                        metadataState.update { current ->
                            current + (contentId to metadata)
                        }
                    }
                } finally {
                    metadataMutex.withLock {
                        inFlightMetadataKeys.remove(contentId)
                    }
                }
            }
        }
    }

    private suspend fun fetchContentMetadata(
        contentId: String,
        contentType: String
    ): ContentMetadata? {
        val typeCandidates = buildList {
            val normalized = contentType.lowercase()
            if (normalized.isNotBlank()) add(normalized)
            if (normalized in listOf("series", "tv")) {
                add("series")
                add("tv")
            } else {
                add("movie")
            }
        }.distinct()

        val idCandidates = buildList {
            add(contentId)
            if (contentId.startsWith("tmdb:")) add(contentId.substringAfter(':'))
            if (contentId.startsWith("trakt:")) add(contentId.substringAfter(':'))
        }.distinct()

        for (type in typeCandidates) {
            for (candidateId in idCandidates) {
                val result = withTimeoutOrNull(3500) {
                    metaRepository.getMetaFromAllAddons(type = type, id = candidateId)
                        .dropWhile { it is NetworkResult.Loading }
                        .firstOrNull()
                } ?: continue

                val meta = (result as? NetworkResult.Success)?.data ?: continue
                val episodes = meta.videos
                    .mapNotNull { video ->
                        val season = video.season ?: return@mapNotNull null
                        val episode = video.episode ?: return@mapNotNull null
                        (season to episode) to EpisodeMetadata(
                            title = video.title,
                            thumbnail = video.thumbnail,
                            runtimeMs = (video.runtime ?: 0).toLong() * 60_000L
                        )
                    }
                    .toMap()

                val addonBackdrop = meta.backdropUrl
                val addonPoster = meta.poster
                val addonRuntimeMs = parseRuntimeToMs(meta.runtime)

                // Fall back to TMDB when addon returns no backdrop/poster, or no runtime for a
                // movie (Trakt API never stores playback duration, so runtime is the only way to
                // show a progress bar for Trakt-sourced movies).
                val needsTmdb = contentId.startsWith("tt") &&
                    ((addonBackdrop == null && addonPoster == null) ||
                     (addonRuntimeMs == 0L && type == "movie"))
                val tmdbImages = if (needsTmdb) {
                    tmdbService.fetchImdbImages(contentId, contentType)
                } else null

                val runtimeMs = addonRuntimeMs.takeIf { it > 0 }
                    ?: tmdbImages?.runtimeMinutes?.let { it.toLong() * 60_000L }
                    ?: 0L

                return ContentMetadata(
                    name = meta.name,
                    poster = addonPoster ?: tmdbImages?.posterUrl,
                    backdrop = addonBackdrop ?: tmdbImages?.backdropUrl,
                    logo = meta.logo,
                    episodes = episodes,
                    runtimeMs = runtimeMs
                )
            }
        }
        return null
    }

    private fun parseRuntimeToMs(raw: String?): Long {
        val minutes = raw?.trim()?.toLongOrNull() ?: return 0L
        return minutes * 60_000L
    }
}

private fun WatchProgress.hasPlaybackToResume(): Boolean =
    !isCompleted() && (position > 0 || progressPercentage > 0f)
