package com.nuvio.tv.data.tvdb

import com.nuvio.tv.domain.model.*

/** A verified native tracker record measured on the playable episode's timeline. */
internal fun projectTrackerParts(record: WatchProgress, nativeIds: List<Long>, videos: List<Video>): List<WatchProgress> {
    if (nativeIds.isEmpty() || record.tvdbCoverageVerified == false) return emptyList()
    val threshold = record.completionThreshold()
    val playable = videos.filter { it.hasResolvedSource }.distinctEpisodeSources()
    return playable.mapNotNull { video ->
        val context = video.tvdbPlaybackContext() ?: return@mapNotNull null
        val ids = context.episodeIds
        if (ids.none(nativeIds::contains)) return@mapNotNull null
        // Use the exact same verified runtimes (and equal-weight fallback) as the outgoing mapping.
        val weights = context.progressWeights(additionalIds = nativeIds)
        val fraction = record.progressPercentage.toDouble()
        val value = projectTvdbFraction(nativeIds, ids, weights, fraction) ?: return@mapNotNull null
        if (fraction > 0.0 && value == 0.0) return@mapNotNull null
        val nativeRanges = nativeIds.progressRanges(weights)
        val completedIds = ids.filter { id ->
            val part = nativeRanges[id] ?: return@filter false
            fraction + 1e-7 >= part.start + threshold * (part.endInclusive - part.start)
        }
        val covered = ids.filter(nativeIds::contains)
        val complete = completedIds.containsAll(ids)
        record.copy(videoId = video.id, season = video.season, episode = video.episode, episodeTitle = video.title,
            nativePause = record.originalEpisodePause(),
            position = 0, duration = 0, progressPercent = if (complete) 100f else (value * 100).toFloat().coerceAtMost(Math.nextDown(100f)),
            tvdbContext = context, tvdbEpisodeId = covered.first(), tvdbEpisodeIds = covered,
            nativeProgressPercent = record.nativeProgressPercent ?: record.progressPercentage * 100,
            tvdbCompletedEpisodeIds = completedIds, completionThresholdOverride = threshold,
            tvdbCoverageVerified = true)
    }
}

/** Stable IDs win over coordinates. Unverifiable legacy records are retained in
 * storage but cannot mark a different episode watched in a selected order. */
internal fun reconcileTvdbProgress(meta: Meta?, progress: Map<Pair<Int, Int>, WatchProgress>, local: List<WatchProgress> = emptyList(),
    projected: List<WatchProgress> = emptyList()): Map<Pair<Int, Int>, WatchProgress> {
    if (meta?.episodeOrder?.effectiveType == null) return progress
    val records = meta.episodeOrder.content.associateBy { it.tvdbId }
    // Synced watched_items carry the provider's season and episode, without an episode ID.
    // Use the verified source coverage, including a native episode shared by two selected parts.
    val nativeHistory by lazy {
        meta.videos.filter { it.hasResolvedSource }.flatMap { it.episodeIdentity?.providerSources.orEmpty() }
            .groupBy { it.coordinates }.mapValues { (_, sources) -> sources.map { it.episodeIds }.distinct().singleOrNull() }
    }
    val identified = (progress.values + local).map { entry ->
        val known = if (entry.tvdbContentIds.isEmpty() && entry.source == WatchProgress.SOURCE_NUVIO_WATCHED &&
            entry.season != null && entry.episode != null) {
            val slot = EpisodeCoordinates(entry.season, entry.episode)
            val coverage = nativeHistory[slot].orEmpty()
            // Legacy cloud records could have been written in the display order.
            // Accept those coordinates only when both interpretations cover the same content.
            coverage.takeIf { entry.lastWatched >= TVDB_NATIVE_CLOUD_PROGRESS_FROM ||
                meta.videos.singleOrNull { it.episodeIdentity?.displayed == slot }?.episodeIdentity?.trackingEpisodeIds == coverage }.orEmpty()
        } else entry.tvdbContentIds
        val ids = known.flatMap { records[it]?.episodeIds ?: listOf(it) }.distinct()
        if (ids.isEmpty()) entry else entry.copy(tvdbEpisodeId = ids.first(), tvdbEpisodeIds = ids,
            tvdbContext = entry.tvdbContext?.copy(episodeIds = ids),
            tvdbCompletedEpisodeIds = entry.tvdbCompletedEpisodeIds?.flatMap { records[it]?.episodeIds ?: listOf(it) }?.distinct())
    }
    return reconcileTvdbVideoRecords(meta.videos, identified, projected)
}

internal fun reconcileTvdbVideoProgress(videos: List<Video>, progress: Map<Pair<Int, Int>, WatchProgress>): Map<Pair<Int, Int>, WatchProgress> {
    return reconcileTvdbVideoRecords(videos, progress.values.toList())
}

private fun reconcileTvdbVideoRecords(videos: List<Video>, progress: List<WatchProgress>, projected: List<WatchProgress> = emptyList()): Map<Pair<Int, Int>, WatchProgress> {
    if (videos.none { it.episodeIdentity != null }) return progress.mapNotNull { p -> p.season?.let { s -> p.episode?.let { e -> (s to e) to p } } }.toMap()
    // Resolve a legacy record only once, not once for every displayed episode.
    // Keep input order for equal timestamps, matching the original reconciliation.
    val byContent = mutableMapOf<Long, MutableList<Int>>()
    val legacyByVideo = mutableMapOf<String, MutableList<Int>>()
    progress.forEachIndexed { index, entry ->
        if (entry.tvdbEpisodeIds?.isEmpty() == true) return@forEachIndexed
        val ids = entry.tvdbContentIds
        if (ids.isNotEmpty()) ids.forEach { byContent.getOrPut(it, ::mutableListOf).add(index) }
        else resolveTvdbProgressVideo(videos, entry)?.id?.let { legacyByVideo.getOrPut(it, ::mutableListOf).add(index) }
    }
    return videos.filter { it.hasResolvedSource }.distinctEpisodeSources().mapNotNull { video ->
        val identity = video.episodeIdentity ?: return@mapNotNull null
        val ids = identity.trackingEpisodeIds.toSet()
        if (ids.isEmpty()) return@mapNotNull null
        val fromNative = projected.filter { it.tvdbContext?.episodeId == identity.tvdbEpisodeId && it.videoId == video.id }
        val entries = (ids.flatMap { byContent[it].orEmpty() } + legacyByVideo[video.id].orEmpty())
            .distinct().sorted().map(progress::get) + fromNative
        if (entries.isEmpty()) return@mapNotNull null
        // A newer replay replaces older completion for the content it covers.
        val complete = ids.filterTo(mutableSetOf()) { id ->
            val covering = entries.filter { if (it in fromNative) id in it.tvdbEpisodeIds.orEmpty() else it.tvdbContentIds.isEmpty() || id in it.tvdbContentIds }
            val latest = covering.maxOfOrNull { it.lastWatched }
            covering.any { entry -> entry.lastWatched == latest &&
                (if (entry.tvdbContentIds.isEmpty()) entry.isCompleted() else id in entry.tvdbWatchedIds) }
        }
        val actual = entries.filter { it in fromNative || it.tvdbContentIds.isEmpty() || it.tvdbContentIds == ids }
            .maxByOrNull { it.lastWatched }
        val latest = entries.maxBy { it.lastWatched }
        // A watch of the whole native episode also dates each selected part. An
        // older play of Part 2 must not make Part 1 look like the most recent watch.
        val entry = if (actual == null ||
            (latest.lastWatched > actual.lastWatched && latest.tvdbWatchedIds.containsAll(ids))) {
            latest.copy(position = 0, duration = 0, progressPercent = null)
        } else actual
        // A longer playable episode can reach its own threshold in the final native segment.
        // The elapsed fraction implies nothing about a missing earlier segment.
        val observed = entry.tvdbEpisodeIds.orEmpty()
        val crossesEnd = entry in fromNative && ids.last() in observed && ids.all { it in complete || it in observed } &&
            entry.progressPercentage >= (entry.completionThresholdOverride ?: 1f)
        val whole = complete.containsAll(ids) || crossesEnd
        (video.season!! to video.episode!!) to entry.copy(videoId = video.id, season = video.season, episode = video.episode,
            nativePause = entry.originalEpisodePause(),
            mdbListHistoryEpisodes = if (whole) nativeMdbListCompletions(entries) else null,
            position = if (whole) entry.duration.coerceAtLeast(1) else entry.position,
            duration = if (whole) entry.duration.coerceAtLeast(1) else entry.duration,
            progressPercent = if (whole) 100f else entry.progressPercent,
            tvdbEpisodeId = ids.first(), tvdbEpisodeIds = ids.toList(), tvdbCompletedEpisodeIds = if (whole) ids.toList() else complete.toList(),
            completionThresholdOverride = if (!whole && entry in fromNative) 1f else entry.completionThresholdOverride,
            tvdbContext = video.tvdbPlaybackContext())
    }.toMap()
}

private fun nativeMdbListCompletions(entries: List<WatchProgress>): Set<EpisodeCoordinates>? {
    if (entries.size == 1) return entries.single().mdbListHistoryEpisodes
    if (entries.none { it.mdbListHistoryEpisodes != null }) return null
    return buildSet { for (entry in entries) entry.mdbListHistoryEpisodes?.let(::addAll) }
}

internal fun resolveTvdbProgressVideo(videos: List<Video>, entry: WatchProgress): Video? =
    if (entry.tvdbEpisodeIds?.isEmpty() == true) null else videos.filter { it.hasResolvedSource }.let { resolved ->
        if (entry.tvdbContext != null) {
            resolved.filter { it.episodeIdentity?.trackingEpisodeIds?.toSet() == entry.tvdbContentIds && entry.tvdbContentIds.isNotEmpty() }
                .singleOrNull { it.episodeIdentity?.tvdbEpisodeId == entry.tvdbContext.episodeId }
                ?: resolved.filter { it.episodeIdentity?.trackingEpisodeIds?.toSet() == entry.tvdbContentIds && entry.tvdbContentIds.isNotEmpty() }.singleOrNull()
        } else if (entry.tvdbEpisodeId != null) {
            resolved.singleOrNull { it.episodeIdentity?.tvdbEpisodeId == entry.tvdbEpisodeId }
                ?: resolved.filter { it.episodeIdentity?.trackingEpisodeId == entry.tvdbEpisodeId }.singleEpisodeSource()
        } else if (entry.trackingProviderId == "simkl") {
            resolved.filter { it.episodeIdentity?.aired?.season == entry.season && it.episodeIdentity?.aired?.episode == entry.episode }.singleEpisodeSource()
        } else {
            val title = entry.episodeTitle?.let(::normalizeEpisodeName)?.takeIf { it.isNotBlank() }
            resolved.filter { video -> title != null && (video.episodeIdentity?.providerSources?.any { ref ->
                ref.videoId == entry.videoId && ref.coordinates.season == entry.season && ref.coordinates.episode == entry.episode &&
                    normalizeEpisodeName(ref.title) == title
            } ?: (video.id == entry.videoId && normalizeEpisodeName(video.title) == title)) }.singleEpisodeSource()
        }
    }
