package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.core.util.parseEpisodeReleaseLocalDate
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.WatchProgress
import java.time.Clock

/** The episode the details page's Play button is for. */
internal data class NextEpisodeChoice(
    val kind: Kind,
    val videoId: String?,
    val season: Int?,
    val episode: Int?,
    val progress: WatchProgress? = null
) {
    /** [PLAY]: nothing watched yet. [CAUGHT_UP]: nothing left that can be watched, so the last one again. */
    enum class Kind { RESUME, NEXT, PLAY, CAUGHT_UP }
}

private val Video.position: Pair<Int, Int>?
    get() = season?.let { s -> episode?.let { s to it } }

private fun Pair<Int, Int>.isAfter(other: Pair<Int, Int>): Boolean =
    first > other.first || (first == other.first && second > other.second)

/**
 * Whether Play may offer [video] to someone who has got to [last]: the rule Continue watching's next up uses. A show
 * without any air date can't be judged, so all of it stays on offer.
 */
internal fun offersNext(
    video: Video,
    last: Pair<Int, Int>,
    showHasDates: Boolean,
    showUnaired: Boolean,
    clock: Clock
): Boolean {
    val position = video.position ?: return false
    if (!position.isAfter(last) || !showHasDates) return true
    return isEpisodeOfferable(video, last.first, showUnaired, clock)
}

/** [episodes] in order; [latestFirst] goes on from the episode watched last, otherwise from the furthest one. */
internal fun chooseNextEpisode(
    episodes: List<Video>,
    latestProgress: WatchProgress?,
    progressMap: Map<Pair<Int, Int>, WatchProgress>,
    watchedEpisodes: Set<Pair<Int, Int>>,
    latestFirst: Boolean,
    showUnaired: Boolean,
    defaultEpisode: Video? = null,
    isResumable: (WatchProgress) -> Boolean = WatchProgress::isInProgress,
    clock: Clock = Clock.systemDefaultZone()
): NextEpisodeChoice {
    fun choice(kind: NextEpisodeChoice.Kind, video: Video?, progress: WatchProgress? = null) =
        NextEpisodeChoice(kind, video?.id, video?.season, video?.episode, progress)

    fun watched(video: Video): Boolean = progressMap[video.position]?.isCompleted() == true || video.position in watchedEpisodes

    val anchored = resolveNextToWatchLatestProgress(latestProgress, progressMap.values, isResumable, !latestFirst)
    val anchor = anchored?.season?.let { s -> anchored.episode?.let { s to it } }
    val last = anchor ?: episodes.lastOrNull(::watched)?.position
    val showHasDates = episodes.any { parseEpisodeReleaseLocalDate(it.released, clock.zone) != null }
    fun offered(video: Video): Boolean = last == null || offersNext(video, last, showHasDates, showUnaired, clock)

    if (anchored != null && anchor != null) {
        val index = episodes.indexOfFirst { it.position == anchor }
        if (isResumable(anchored)) {
            return NextEpisodeChoice(
                NextEpisodeChoice.Kind.RESUME, episodes.getOrNull(index)?.id ?: anchored.videoId, anchor.first, anchor.second, anchored
            )
        }
        if (anchored.isCompleted() && index >= 0) {
            val following = episodes.drop(index + 1)
            val next = if (latestFirst) following.firstOrNull()?.takeIf(::offered)
                else following.firstOrNull { !watched(it) && offered(it) }
            if (next != null) return choice(NextEpisodeChoice.Kind.NEXT, next)
        }
    }

    val resumable = resumableEntries(progressMap.values, isResumable, !latestFirst)
    for (video in episodes) {
        val progress = progressMap[video.position]
        if (progress != null) {
            if (progress in resumable) return choice(NextEpisodeChoice.Kind.RESUME, video, progress)
            continue
        }
        if (video.position in watchedEpisodes || !offered(video)) continue
        return if (progressMap.isNotEmpty()) choice(NextEpisodeChoice.Kind.NEXT, video)
            else choice(NextEpisodeChoice.Kind.PLAY, defaultEpisode ?: video)
    }
    return choice(NextEpisodeChoice.Kind.CAUGHT_UP, episodes.lastOrNull(::watched) ?: episodes.lastOrNull())
}

/**
 * [progress] with the finished episodes some trackers leave out of it, so an episode finished later counts as later.
 * [finishedAt] holds this box's own marks; only those the page counts as watched are taken.
 */
internal fun withFinishedMarks(
    progress: Map<Pair<Int, Int>, WatchProgress>,
    finishedAt: Map<Pair<Int, Int>, Long>,
    watchedEpisodes: Set<Pair<Int, Int>>,
    episodes: List<Video>,
    contentId: String
): Map<Pair<Int, Int>, WatchProgress> {
    val added = episodes.mapNotNull { video ->
        val position = video.position?.takeIf { it in watchedEpisodes } ?: return@mapNotNull null
        val at = finishedAt[position]?.takeIf { it > 0L } ?: return@mapNotNull null
        val known = progress[position]
        if (known != null && (known.isCompleted() || known.lastWatched >= at)) return@mapNotNull null
        position to finishedEpisode(contentId, video, at)
    }
    return if (added.isEmpty()) progress else progress + added
}

internal fun finishedEpisode(contentId: String, video: Video, watchedAt: Long) = WatchProgress(
    contentId = contentId, contentType = "series", name = "", poster = null, backdrop = null, logo = null,
    videoId = video.id, season = video.season, episode = video.episode, episodeTitle = video.title,
    position = 1L, duration = 1L, lastWatched = watchedAt, progressPercent = 100f
)
