package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.domain.model.NextToWatch
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.ui.screens.home.CompletedEpisodeSeed
import com.nuvio.tv.ui.screens.home.isInProgressSupersededByNewerCompletion

private fun completedSeeds(entries: Collection<WatchProgress>): List<CompletedEpisodeSeed> = entries.mapNotNull { progress ->
    val season = progress.season ?: return@mapNotNull null
    val episode = progress.episode ?: return@mapNotNull null
    if (!progress.isCompleted()) return@mapNotNull null
    CompletedEpisodeSeed(season = season, episode = episode, completedAt = progress.lastWatched)
}

/** Episodes still open to resume: started, and not left behind by a later finished one. */
internal fun resumableEntries(
    entries: Collection<WatchProgress>,
    isResumable: (WatchProgress) -> Boolean,
    nextUpFromFurthestEpisode: Boolean
): List<WatchProgress> {
    val seeds = completedSeeds(entries)
    return entries.filter { isResumable(it) && !isInProgressSupersededByNewerCompletion(it, seeds, nextUpFromFurthestEpisode) }
}

internal fun resolveNextToWatchLatestProgress(
    latestProgress: WatchProgress?,
    progressEntries: Collection<WatchProgress>,
    isResumable: (WatchProgress) -> Boolean,
    nextUpFromFurthestEpisode: Boolean = false
): WatchProgress? {
    val resumeOverride = resumableEntries(progressEntries, isResumable, nextUpFromFurthestEpisode)
        .maxWithOrNull(
            compareBy<WatchProgress> { it.lastWatched }
                .thenBy { it.season ?: 0 }
                .thenBy { it.episode ?: 0 }
        )
    return when {
        resumeOverride != null && (
            latestProgress == null ||
                !isResumable(latestProgress) ||
                resumeOverride.lastWatched >= latestProgress.lastWatched
            ) -> resumeOverride
        else -> latestProgress
    }
}

internal fun hasNextToWatchData(
    progressMap: Map<Pair<Int, Int>, WatchProgress>,
    watchedEpisodes: Set<Pair<Int, Int>>,
    serverStateCount: Int = 0
): Boolean = progressMap.isNotEmpty() || watchedEpisodes.isNotEmpty() || serverStateCount > 0

/**
 * Prefers what the observers already hold over a one-shot repository read, which with a
 * remote provider can still be the empty seed value.
 */
internal inline fun pickNextToWatchInputs(
    observedProgress: Map<Pair<Int, Int>, WatchProgress>,
    observedWatched: Set<Pair<Int, Int>>,
    readProgress: () -> Map<Pair<Int, Int>, WatchProgress>,
    readWatched: () -> Set<Pair<Int, Int>>
): Pair<Map<Pair<Int, Int>, WatchProgress>, Set<Pair<Int, Int>>> =
    observedProgress.ifEmpty(readProgress) to observedWatched.ifEmpty(readWatched)

/**
 * A target worked out from real progress or watched data is never replaced by one worked
 * out from nothing.
 */
internal fun shouldReplaceNextToWatch(
    current: NextToWatch?,
    currentFromData: Boolean,
    candidate: NextToWatch,
    candidateFromData: Boolean
): Boolean = when {
    current == null -> true
    current == candidate -> false
    candidateFromData -> true
    else -> !currentFromData
}
