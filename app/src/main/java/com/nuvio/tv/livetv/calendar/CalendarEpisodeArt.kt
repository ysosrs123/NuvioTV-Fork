package com.nuvio.tv.livetv.calendar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import coil3.request.ImageRequest
import coil3.request.transformations
import com.nuvio.tv.data.cw.CwProjection
import com.nuvio.tv.domain.model.WatchedItem
import com.nuvio.tv.ui.util.BlurTransformation

internal class CalendarWatchedEpisodes(items: List<WatchedItem>) {
    private val bySeriesId = mutableMapOf<String, MutableSet<Long>>()
    private val bySeriesNumber = mutableMapOf<String, MutableSet<Pair<Int, Int>>>()

    init {
        for (item in items) {
            val season = item.season ?: continue
            val episode = item.episode ?: continue
            val ids = item.tvdbEpisodeIds.orEmpty().ifEmpty { listOfNotNull(item.tvdbEpisodeId) }
            if (ids.isEmpty()) bySeriesNumber.getOrPut(item.contentId) { mutableSetOf() }.add(season to episode)
            else bySeriesId.getOrPut(item.contentId) { mutableSetOf() }.addAll(ids)
        }
    }

    fun watched(id: String, row: CalendarItem): Boolean =
        row.airedTvdbId in bySeriesId[id].orEmpty() || (row.season to row.episode) in bySeriesNumber[id].orEmpty()
}

internal fun CalendarItem.withEpisodeArt(history: CwProjection?, blurUnwatched: Boolean,
    trackerWatches: CalendarWatchedEpisodes? = null): CalendarItem {
    if (kind != CalendarKind.EPISODE || contentId == null) return this
    val ids = seriesAliases + contentId
    var still = episodeStill
    var watched = false
    for (id in ids) {
        val member = history?.members?.get(id)
        val next = member?.nextUp
        if (still == null && next != null && matchesAiring(next.season, next.episode,
                next.tvdbContext?.episodeIds ?: listOfNotNull(next.tvdbEpisodeId))) still = next.thumbnail
        val paused = member?.inProgress
        if (still == null && paused != null && matchesAiring(paused.season, paused.episode,
                paused.tvdbContext?.episodeIds.orEmpty())) still = paused.episodeThumbnail
        if (trackerWatches?.watched(id, this) == true || history?.completed?.get(id)?.values?.any { done ->
                if (done.contentIds.isNotEmpty()) airedTvdbId in done.watchedIds
                else matchesAiring(done.season, done.episode, emptyList())
            } == true) watched = true
    }
    return if (still.isNullOrBlank() || still == artwork) this else copy(displayStill = still, blurStill = blurUnwatched && !watched)
}

private fun CalendarItem.matchesAiring(s: Int?, e: Int?, canonical: Collection<Long>) =
    if (canonical.isNotEmpty()) airedTvdbId in canonical else season != null && episode != null && season == s && episode == e

@Composable
internal fun calendarImageModel(row: CalendarItem): Any? {
    val uri = row.displayStill ?: return row.artwork
    if (!row.blurStill) return uri
    val context = LocalContext.current
    return remember(uri, context) { ImageRequest.Builder(context).data(uri).transformations(BlurTransformation()).build() }
}
