package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.core.util.parseEpisodeReleaseInstant
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.watchableEpisodes
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/**
 * Watchable episodes of the title that is open, with each release date parsed once per episode
 * list instead of on every watch-progress change.
 */
internal class WatchableEpisodesLookup(
    private val parseRelease: (String) -> Instant? = { parseEpisodeReleaseInstant(it, ZoneId.systemDefault()) }
) {
    private var source: List<Video>? = null
    private val releases = HashMap<String, Instant?>()

    @Synchronized
    fun watchableEpisodes(videos: List<Video>, now: Instant = Instant.now()): List<Video> {
        if (source !== videos) {
            source = videos
            releases.clear()
        }
        return videos.watchableEpisodes(Clock.fixed(now, ZoneId.systemDefault())) { raw ->
            if (raw == null) return@watchableEpisodes null
            val release = if (releases.containsKey(raw)) {
                releases[raw]
            } else {
                parseRelease(raw).also { releases[raw] = it }
            }
            release?.let { !it.isAfter(now) }
        }
    }
}

/** Null when the title has no watchable episodes, so the badge is left as it is. */
internal fun seriesFullyWatched(
    episodes: List<Video>,
    watchedEpisodes: Set<Pair<Int, Int>>,
    progressMap: Map<Pair<Int, Int>, WatchProgress>
): Boolean? {
    if (episodes.isEmpty()) return null
    return episodes.all { video ->
        val key = video.season!! to video.episode!!
        key in watchedEpisodes || progressMap[key]?.isCompleted() == true
    }
}
