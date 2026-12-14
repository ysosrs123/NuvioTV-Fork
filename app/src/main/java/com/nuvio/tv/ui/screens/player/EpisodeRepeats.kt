package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Video

/**
 * Some add-ons list one episode several times. One row per season and episode is kept: the one playing now,
 * else the one with the most details, else the first. Videos without a season or episode number stay as they are.
 */
internal fun episodesWithoutRepeats(videos: List<Video>, playingId: String? = null): List<Video> {
    val byEpisode = HashMap<Pair<Int, Int>, MutableList<Int>>()
    videos.forEachIndexed { index, v ->
        if (v.season != null && v.episode != null) byEpisode.getOrPut(v.season to v.episode) { ArrayList(1) } += index
    }
    if (byEpisode.values.all { it.size == 1 }) return videos
    val dropped = HashSet<Int>()
    byEpisode.values.filter { it.size > 1 }.forEach { indexes ->
        val keep = indexes.firstOrNull { videos[it].id == playingId } ?: indexes.maxBy { detail(videos[it]) }
        indexes.filterTo(dropped) { it != keep }
    }
    return videos.filterIndexed { index, _ -> index !in dropped }
}

private fun detail(video: Video): Int = listOf(
    !video.thumbnail.isNullOrBlank(),
    !video.overview.isNullOrBlank(),
    !video.released.isNullOrBlank(),
    video.title.isNotBlank(),
    video.runtime != null,
    video.rating != null
).count { it }
