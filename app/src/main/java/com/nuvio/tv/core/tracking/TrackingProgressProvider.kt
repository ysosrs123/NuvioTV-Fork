package com.nuvio.tv.core.tracking

import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf

/** Keep the latest actual completion across aliases and duplicate history rows.
 * An unknown date still supports a watched badge, but gives CW no removal evidence. */
internal fun <T> movieCompletionIndex(rows: Sequence<T>, ids: (T) -> Iterable<String>,
    watchedAt: (T) -> Long?): Map<String, Long?> = buildMap {
    for (row in rows) {
        val at = watchedAt(row)?.takeIf { it > 0 }
        for (id in ids(row)) {
            val previous = get(id)
            if (previous == null || (at != null && at > previous)) put(id, at)
        }
    }
}

interface TrackingProgressProvider {
    val providerId: TrackingProviderId
    val isAuthenticated: Flow<Boolean>
    suspend fun pauseRemovalAccount(): String? = null
    val allProgress: Flow<List<WatchProgress>>
    val remoteProgressLoaded: Flow<Boolean>
    val nextUpSeeds: Flow<List<WatchProgress>>
    val watchedMovieIds: Flow<Set<String>>
    /** Completed episodes in the same numbering as nextUpSeeds, before selecting one per series. */
    suspend fun completedNextUpHistory(contentId: String): List<WatchProgress> =
        episodeProgress(contentId).first().values.filter { it.isCompleted() }
    /** Actual watch times, in epoch milliseconds, indexed by movie identity for this profile. */
    fun movieCompletionTimes(profileId: Int): Flow<Map<String, Long?>> = flowOf(emptyMap())
    fun confirmsRemovedWatch(profileId: Int, event: WatchProgress): Boolean = false

    /**
     * The ids in [watchedMovieIds] that the provider itself reports or has accepted, without
     * optimistic entries it has not confirmed. A single item marked watched while this provider is
     * the source stays a pending local mark until it shows up here.
     */
    val reportedWatchedMovieIds: Flow<Set<String>>
        get() = watchedMovieIds

    val ownsCompletedHistoryProjection: Boolean
        get() = false
    val clearsLocalProgressOnSelection: Boolean
        get() = false
    val watchedItems: Flow<List<WatchedItem>>
        get() = flowOf(emptyList())
    val tasteHistory: Flow<List<WatchedItem>>
        get() = watchedItems

    fun episodeProgress(contentId: String): Flow<Map<Pair<Int, Int>, WatchProgress>>
    fun loadedEpisodeProgress(contentId: String): Map<Pair<Int, Int>, WatchProgress>? = null
    /** Native records for a selected TVDB order, before any addon renumbering or slot merging. */
    fun nativeEpisodeRecords(contentId: String): Flow<List<WatchProgress>>? = null
    fun airedEpisodeOrder(contentId: String): Flow<List<Pair<Int, Int>>>
    fun isWatched(
        contentId: String,
        videoId: String?,
        season: Int?,
        episode: Int?
    ): Flow<Boolean>
    suspend fun watchedShowEpisodes(): Map<String, Set<Pair<Int, Int>>>
    /** Series identities with episode history already on this device. Never initiates a tracker sync. */
    suspend fun cachedWatchedShowIds(profileId: Int, watchedDuring: LongRange? = null): Set<String> = emptySet()
    suspend fun showIdSiblings(): Map<String, Set<String>>
    fun isWatchedByVideoId(videoId: String, episode: Int): Boolean? = null
    suspend fun refresh(intent: TrackingRefreshIntent)
    /** Returns after the selected source's playback AND history refresh have completed. */
    suspend fun refreshForContinueWatching(intent: TrackingRefreshIntent) = refresh(intent)
    /** Confirmation excludes locally optimistic echoes of the same device write. */
    suspend fun confirmedContinueWatchingProgress(): List<WatchProgress> = allProgress.first() + nextUpSeeds.first()
    /** Includes episode-level confirmation for outstanding device pauses when the provider supports it. */
    suspend fun confirmedContinueWatchingProgress(pausedShows: Set<String>): List<WatchProgress> =
        confirmedContinueWatchingProgress()
    suspend fun watchBaseline(target: TrackingMediaReference): TrackingWatchBaseline {
        val episode = requireNotNull(target.episode)
        val prior = watchedItems.first().filter { it.contentId == target.catalog?.contentId &&
            it.season == episode.season && it.episode == episode.number }.maxByOrNull { it.watchedAt }
        return TrackingWatchBaseline(target, true, prior?.watchedAt)
    }
    /** True only after this dated play was removed. Never fall back to unwatch-all. */
    suspend fun removeWatchEvent(target: TrackingMediaReference, event: TrackingWatchEvent): Boolean =
        throw UnsupportedOperationException("Individual watch removal unavailable")
    suspend fun removeEpisodePause(target: TrackingMediaReference, resume: WatchProgress, guard: EpisodePauseGuard? = null) {
        throw UnsupportedOperationException("Episode pause removal unavailable")
    }
    suspend fun removeProgress(contentId: String, season: Int?, episode: Int?)
    fun applyOptimisticProgress(progress: WatchProgress, quiet: Boolean)
    fun applyOptimisticProgressBatch(progressList: List<WatchProgress>, quiet: Boolean) {
        progressList.forEach { progress -> applyOptimisticProgress(progress, quiet) }
    }
    fun applyOptimisticRemoval(contentId: String, season: Int?, episode: Int?)
    fun applyOptimisticRemovalBatch(contentId: String, episodes: List<Pair<Int, Int>>) {
        episodes.forEach { (season, episode) -> applyOptimisticRemoval(contentId, season, episode) }
    }
    fun clearOptimistic()
    fun retainsLocalProgress(contentId: String): Boolean = false
    fun retainsLocalWatchedEpisode(item: WatchedItem): Boolean = false
    fun isHiddenFromProgress(contentId: String): Boolean
    fun continueWatchingCutoffEpochMs(daysCap: Int, nowEpochMs: Long): Long? = null
    fun shouldUseAsNextUpSeed(progress: WatchProgress, nowEpochMs: Long): Boolean =
        progress.isCompleted()
    fun normalizeParentContentId(parentContentId: String, videoId: String?): String = parentContentId
    suspend fun prepareNextUpSeed(progress: WatchProgress): WatchProgress

    /**
     * The progress, in percent, from which this source counts a stop as a watch, for a playback whose
     * content ends at [contentEndPercent]. Null when the source has no bar of its own.
     *
     * While the provider is the progress source, what it reports is what the app shows as watched,
     * so the local completion follows its bar instead of deciding against it.
     */
    suspend fun completionThresholdPercent(contentEndPercent: Double?): Double? = null
}

/**
 * The completion threshold a local progress row carries, as the fraction [WatchProgress] reads, when
 * the progress source counts a watch only from a higher point than the app's own bar.
 *
 * It only ever raises the bar: below it the row and the source already agree, and a source that
 * counts a watch earlier shows it as watched from its own data anyway.
 */
internal fun localCompletionThresholdFor(sourceThresholdPercent: Double?): Float? {
    val fraction = sourceThresholdPercent
        ?.takeIf { percent -> percent.isFinite() }
        ?.let { percent -> (percent / 100.0).toFloat() }
        ?: return null
    if (fraction <= WatchProgress.COMPLETED_THRESHOLD) return null
    return fraction.coerceAtMost(1f)
}

/** A delayed removal may only clear a session present at the time of the action and in the selected part. */
data class EpisodePauseGuard(val profileId: Int, val through: Long,
    val partRanges: List<ClosedFloatingPointRange<Double>> = emptyList(),
    val exactTime: Boolean = false) {
    fun accepts(at: Long?, percent: Number?): Boolean {
        if (at == null || at <= 0 || at > through || exactTime && at != through) return false
        if (partRanges.isEmpty()) return true
        val fraction = percent?.toDouble()?.div(100) ?: return false
        return partRanges.any { fraction > it.start && fraction <= it.endInclusive }
    }
}

@Singleton
class TrackingProgressProviderRegistry @Inject constructor(
    providers: Set<@JvmSuppressWildcards TrackingProgressProvider>
) {
    private val providersById = providers.associateBy(TrackingProgressProvider::providerId)

    init {
        require(providersById.size == providers.size)
    }

    fun providers(): List<TrackingProgressProvider> =
        providersById.values.sortedBy { it.providerId.ordinal }

    fun provider(id: TrackingProviderId): TrackingProgressProvider? = providersById[id]
}

@Singleton
class TrackingHistoryWriterRegistry @Inject constructor(
    writers: Set<@JvmSuppressWildcards TrackingHistoryWriter>
) {
    private val writersById = writers.associateBy(TrackingHistoryWriter::providerId)

    init {
        require(writersById.size == writers.size)
    }

    fun writers(): List<TrackingHistoryWriter> =
        writersById.values.sortedBy { it.providerId.ordinal }

    fun writer(id: TrackingProviderId): TrackingHistoryWriter? = writersById[id]
}
