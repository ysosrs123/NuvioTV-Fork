package com.nuvio.tv.data.mdblist

import com.nuvio.tv.core.tracking.TrackingEpisode
import com.nuvio.tv.core.tracking.TrackingExternalIds
import com.nuvio.tv.data.tvdb.TvdbTrackingTarget
import com.nuvio.tv.data.tvdb.tvdbEpisodeMatchTitle
import com.nuvio.tv.domain.model.EpisodeContentIdentity
import com.nuvio.tv.domain.model.EpisodeCoordinates
import com.nuvio.tv.domain.model.Meta
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject

/** Public episode metadata fetched through the active MDBList account. Cache reads separately from watch mutations. */
internal class MdbListEpisodeCatalogue(private val api: MdbListApiClient, private val scope: () -> MdbListAuthScope,
    private val now: () -> Long) {
    private data class Cached(val timestamp: Long, val body: JsonObject?)
    private val mutex = Mutex()
    private val pages = object : LinkedHashMap<Pair<MdbListAuthScope, String>, Cached>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<MdbListAuthScope, String>, Cached>?) = size > 64
    }

    private suspend fun page(account: MdbListAuthScope, path: String): JsonObject? = mutex.withLock {
        val key = account to path
        pages[key]?.takeIf { now() - it.timestamp in 0 until 6 * 60 * 60_000L }?.let { return@withLock it.body }
        val response = api.get(path, scope = account, acceptedStatuses = setOf(404))
        val body = if (response.status == 404) null else mdbListResponseElement(response.body).objectValue()
        pages[key] = Cached(now(), body)
        body
    }

    suspend fun targets(meta: Meta, ids: Set<Long>, slots: Set<EpisodeCoordinates> = emptySet()): List<TvdbTrackingTarget> {
        val order = meta.episodeOrder ?: return emptyList()
        val account = scope()
        val show = page(account, "/tvdb/show/${order.seriesId}/") ?: return emptyList()
        val external = show.objectValue("ids")
        val parent = (external?.number("tmdb") ?: show.number("tmdb_id"))?.takeIf { it > 0 } ?: return emptyList()
        val imdb = external?.text("imdb") ?: show.text("imdb_id")
        val echoedTvdb = external?.number("tvdb") ?: show.number("tvdb_id")
        if (echoedTvdb != null && echoedTvdb != order.seriesId) return emptyList()
        val expectedImdb = meta.imdbId ?: meta.id.takeIf(String::isMdbListImdbId)
        if (expectedImdb != null && imdb != null && imdb != expectedImdb) return emptyList()
        if (echoedTvdb == null && (imdb == null || imdb != expectedImdb)) return emptyList()
        val nativeIds = TrackingExternalIds(imdb = imdb, tmdb = parent, tvdb = order.seriesId.toString())
        val official = order.content.filter { it.officialCoordinates != null }.groupBy { requireNotNull(it.officialCoordinates) }
        val map = page(account, "/shows/$parent/tvdb-map")
        val targets = if (map != null) {
            if (map.number("tmdb") != parent || map.number("tvdb") != order.seriesId) return emptyList()
            mappedTargets(map, nativeIds, official)
        } else {
            // A 404 alone proves nothing about an episode. Require the addon's identified episode and
            // a unique matching broadcast date in MDBList's own native season before using its slot.
            val sources = meta.videos.asSequence().mapNotNull { it.episodeIdentity }.filter { it.contentVerified }
                .flatMap { it.providerSources.asSequence() }.filter { it.episodeIds.size == 1 }.distinct()
                .groupBy { it.episodeIds.single() }
            val seasons = (slots.map { it.season } + official.filterValues { rows ->
                rows.any { row -> row.episodeIds.any(ids::contains) }
            }.keys.map { it.season }).distinct()
            val verified = mutableListOf<TvdbTrackingTarget>()
            for (season in seasons) {
                val candidates = official.filterKeys { it.season == season }.mapNotNull { (slot, rows) ->
                    val row = rows.singleOrNull() ?: return@mapNotNull null
                    if ((slot !in slots && row.tvdbId !in ids) || row.episodeIds != listOf(row.tvdbId)) return@mapNotNull null
                    val source = sources[row.tvdbId]?.singleOrNull() ?: return@mapNotNull null
                    if ((source.providerTvdbEpisodeId == null || source.providerTvdbEpisodeId == row.tvdbId) &&
                        tvdbEpisodeMatchTitle(source.title) == tvdbEpisodeMatchTitle(row.title)) row else null
                }
                if (candidates.isEmpty()) continue
                val dates = page(account, "/shows/$parent/seasons/$season/air-dates") ?: continue
                if (dates.number("tmdb") != parent || dates.integer("season") != season) continue
                val nativeRows = dates.arrayValue("episodes").map { it.objectValue() }
                val nativeByDate = nativeRows.groupBy { it.text("air_date")?.take(10) }
                val nativeBySlot = nativeRows.groupBy { it.integer("episode") }
                val officialByDate = official.filterKeys { it.season == season }.values.flatten().groupBy { it.aired?.take(10) }
                for (row in candidates) {
                    val date = row.aired?.take(10) ?: continue
                    val slot = requireNotNull(row.officialCoordinates)
                    val native = nativeByDate[date]?.singleOrNull() ?: continue
                    if (officialByDate[date]?.size != 1 || nativeBySlot[slot.episode]?.singleOrNull() != native) continue
                    val episodeId = native.number("tmdb")?.takeIf { it > 0 } ?: continue
                    verified += TvdbTrackingTarget(TrackingEpisode(season, slot.episode, row.title, row.tvdbId,
                        tmdbId = episodeId, numberingProvider = "mdblist"), setOf(row.tvdbId), nativeIds)
                }
            }
            verified
        }
        if (scope() != account) throw CancellationException("MDBList account changed")
        return targets.filter { target ->
            target.contentIds.any(ids::contains) || (target.parentIds == nativeIds &&
                target.episode.season?.let { EpisodeCoordinates(it, target.episode.number) in slots } == true)
        }
    }

    private fun mappedTargets(map: JsonObject, parent: TrackingExternalIds,
        official: Map<EpisodeCoordinates, List<EpisodeContentIdentity>>): List<TvdbTrackingTarget> {
        data class Native(val parent: Long, val season: Int, val number: Int)
        val rows = map.arrayValue("episodes").map { it.objectValue() }
        val grouped = mutableMapOf<Native, MutableList<EpisodeContentIdentity?>>()
        for (row in rows) {
            val source = EpisodeCoordinates(row.integer("season") ?: return emptyList(), row.integer("episode") ?: return emptyList())
            val season = row.integer("tmdb_season")?.takeIf { it >= 0 } ?: return emptyList()
            val first = row.integer("tmdb_episode")?.takeIf { it > 0 } ?: return emptyList()
            val count = row.integer("spans") ?: 1
            if (count !in 1..100 || first > Int.MAX_VALUE - count) return emptyList()
            val destination = row.number("show_tmdb") ?: requireNotNull(parent.tmdb)
            for (number in first until first + count) {
                grouped.getOrPut(Native(destination, season, number)) { mutableListOf() } +=
                    official[source]?.singleOrNull().takeIf { count == 1 }
            }
        }
        return grouped.mapNotNull { (native, records) ->
            if (records.any { it == null } || native.parent < 1) return@mapNotNull null
            val members = records.filterNotNull().distinct()
            val single = members.singleOrNull()
            val destination = if (parent.tmdb == native.parent) parent else TrackingExternalIds(tmdb = native.parent)
            TvdbTrackingTarget(TrackingEpisode(native.season, native.number, single?.title, single?.tvdbId,
                numberingProvider = "mdblist"), members.flatMap { it.episodeIds }.toSet(), destination)
        }
    }
}
