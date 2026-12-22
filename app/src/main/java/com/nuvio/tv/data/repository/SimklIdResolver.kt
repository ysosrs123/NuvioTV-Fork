package com.nuvio.tv.data.repository

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.nuvio.tv.data.simkl.SimklApiConfiguration
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

private data class RedirectResult(val type: String, val simklId: Long)

private fun parseRedirectLocation(location: String): RedirectResult? {
    val segments = location.substringBefore('?').split('/')
    val typeIndex = segments.indexOfLast { it == "anime" || it == "tv" || it == "movies" }
    val type = segments.getOrNull(typeIndex) ?: return null
    val id = segments.getOrNull(typeIndex + 1)?.toLongOrNull() ?: return null
    return RedirectResult(type, id)
}

@Singleton
class SimklIdResolver @Inject constructor(
    @Named("simkl") private val okHttpClient: OkHttpClient,
    private val simklConfig: SimklApiConfiguration
) {
    private val clientId = simklConfig.clientId
    private val appName = simklConfig.appName
    private val appVersion = simklConfig.appVersion

    data class ResolvedIds(
        val simklId: Long,
        val type: String,
        val mal: String? = null,
        val anilist: String? = null,
        val kitsu: String? = null,
        val imdb: String? = null,
        val tvdbSeason: Int? = null,
        val tmdb: String? = null,
        val tvdb: String? = null,
        /** "tv", "movie", "ova", ... for an anime; null when Simkl doesn't say. */
        val animeType: String? = null,
        /** The other anime entries under the same show id (later seasons, second halves), oldest first. */
        val sameShow: List<SameShowEntry> = emptyList(),
        /** The TVDB seasons this entry has episodes in; empty when Simkl doesn't say. */
        val tvdbSeasons: Set<Int> = emptySet()
    )

    data class SameShowEntry(
        val simklId: Long,
        val anilist: String?,
        val mal: String? = null,
        val kitsu: String? = null
    )

    data class EpisodeMapping(
        val animeEpisode: Int,
        val tvdbSeason: Int,
        val tvdbEpisode: Int
    )

    private val idsCache = ConcurrentHashMap<String, ResolvedIds?>()
    private val episodeCache = ConcurrentHashMap<Long, List<EpisodeMapping>>()

    suspend fun resolveIds(source: String, id: String, contentTypeHint: String? = null): ResolvedIds? {
        val cacheKey = if (contentTypeHint != null) "$source:$id:$contentTypeHint" else "$source:$id"
        idsCache[cacheKey]?.let { return it }
        if (clientId.isBlank()) return null

        return try {
            val redirect = resolveViaRedirect(source, id, contentTypeHint) ?: return null

            val detailsBody = httpGet("$baseUrl/${redirect.type}/${redirect.simklId}?extended=full&${commonParams()}") ?: return null
            val details = JSONObject(detailsBody)
            val ids = details.optJSONObject("ids")

            ResolvedIds(
                simklId = redirect.simklId,
                type = redirect.type,
                mal = ids?.optString("mal")?.takeIf { it.isNotBlank() },
                anilist = ids?.optString("anilist")?.takeIf { it.isNotBlank() },
                kitsu = ids?.optString("kitsu")?.takeIf { it.isNotBlank() },
                imdb = ids?.optString("imdb")?.takeIf { it.isNotBlank() },
                tvdbSeason = details.optInt("season", -1).takeIf { it > 0 },
                tmdb = ids?.optString("tmdb")?.takeIf { it.isNotBlank() },
                tvdb = ids?.optString("tvdb")?.takeIf { it.isNotBlank() },
                animeType = details.optString("anime_type").takeIf { it.isNotBlank() },
                sameShow = sameShowEntries(details),
                tvdbSeasons = mappedTvdbSeasons(details, redirect.simklId)
            ).also { idsCache[cacheKey] = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "resolveIds $source:$id failed: ${e.message}")
            null
        }
    }

    suspend fun getEpisodeMapping(simklId: Long, type: String = "anime"): List<EpisodeMapping> {
        episodeCache[simklId]?.let { return it }
        if (clientId.isBlank()) return emptyList()

        return try {
            val body = httpGet("$baseUrl/$type/episodes/$simklId?${commonParams()}") ?: return emptyList()
            val episodes = JSONArray(body)
            val mapping = mutableListOf<EpisodeMapping>()
            for (i in 0 until episodes.length()) {
                val ep = episodes.getJSONObject(i)
                val epNum = ep.optInt("episode", -1)
                val tvdb = ep.optJSONObject("tvdb") ?: continue
                val tvdbSeason = tvdb.optInt("season", -1)
                val tvdbEpisode = tvdb.optInt("episode", -1)
                if (epNum > 0 && tvdbSeason > 0 && tvdbEpisode > 0) {
                    mapping.add(EpisodeMapping(epNum, tvdbSeason, tvdbEpisode))
                }
            }
            mapping.also { episodeCache[simklId] = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d(TAG, "getEpisodeMapping $type:$simklId failed: ${e.message}")
            emptyList()
        }
    }

    suspend fun resolveEpisodeTvdb(source: String, id: String, episode: Int): Pair<Int, Int>? {
        val ids = resolveIds(source, id) ?: return null
        val entry = getEpisodeMapping(ids.simklId, ids.type).firstOrNull { it.animeEpisode == episode }
        return entry?.let { it.tvdbSeason to it.tvdbEpisode }
    }

    /**
     * The ids (MAL, AniList, Kitsu) of the anime entry that holds a TVDB-style season and episode. Null when a later
     * season can't be placed: the first season's ids would give another episode's times.
     */
    suspend fun resolveIdsForImdbEpisode(
        imdbId: String,
        season: Int,
        episode: Int
    ): ResolvedIds? = withContext(Dispatchers.Default) {
        val base = resolveIds("imdb", imdbId) ?: return@withContext null
        if (base.type != "anime" || base.animeType == "movie" || season < 1) return@withContext base

        val search = findEpisodeEntry(base, season, episode)
        val entry = search.entry
        when {
            entry == null -> {
                val onlyEntry = !search.anyMapped && base.sameShow.isEmpty() &&
                    (season == base.tvdbSeason || season in base.tvdbSeasons)
                base.takeIf { season == 1 || onlyEntry }
            }
            entry.simklId == base.simklId -> base
            else -> base.copy(
                simklId = entry.simklId,
                mal = entry.mal,
                anilist = entry.anilist,
                kitsu = entry.kitsu,
                tvdbSeason = season,
                animeType = null,
                sameShow = emptyList(),
                tvdbSeasons = emptySet()
            )
        }
    }

    private suspend fun resolveViaRedirect(source: String, id: String, contentTypeHint: String? = null): RedirectResult? {
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val typeParam = when (contentTypeHint?.trim()?.lowercase()) {
                "movie", "film" -> "&type=movie"
                "series", "tv", "show", "tvshow" -> "&type=tv"
                "anime" -> "&type=anime"
                else -> ""
            }
            val url = "$baseUrl/redirect?to=simkl&$source=$id$typeParam&${commonParams()}"
            val noRedirectClient = okHttpClient.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
            val request = Request.Builder().url(url).get().build()
            val response = noRedirectClient.newCall(request).execute()
            val location = response.header("Location")
            response.close()
            location?.let { parseRedirectLocation(it) }
        }
    }

    @Suppress("BlockingMethodInNonBlockingContext")
    private suspend fun httpGet(url: String): String? {
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val request = Request.Builder().url(url).get().build()
            okHttpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            }
        }
    }

    private fun commonParams() = "client_id=$clientId&app-name=$appName&app-version=$appVersion"
    private val baseUrl get() = simklConfig.baseUrl

    companion object {
        private const val TAG = "SimklIdResolver"
    }
}

/** [entry] is null when no entry covers the episode; [anyMapped] tells whether any had episode numbers at all. */
internal class EpisodeSearch(val entry: SimklIdResolver.SameShowEntry?, val anyMapped: Boolean)

/**
 * Finds which entry of [base]'s show holds a TVDB episode, by the entries' own episode numbers. [onMapped] gets every
 * entry looked at on the way.
 */
internal suspend fun SimklIdResolver.findEpisodeEntry(
    base: SimklIdResolver.ResolvedIds,
    season: Int,
    episode: Int,
    onMapped: (SimklIdResolver.SameShowEntry, List<SimklIdResolver.EpisodeMapping>) -> Unit = { _, _ -> }
): EpisodeSearch {
    var anyMapped = false
    for (entry in likeliestFirst(base, season)) {
        val mapping = getEpisodeMapping(entry.simklId)
        if (mapping.isEmpty()) continue
        anyMapped = true
        onMapped(entry, mapping)
        if (mapping.any { it.tvdbSeason == season && it.tvdbEpisode == episode }) return EpisodeSearch(entry, true)
    }
    return EpisodeSearch(null, anyMapped)
}

/** Each entry costs a request, so start where the season should be: the entries are in order of year. */
private fun likeliestFirst(base: SimklIdResolver.ResolvedIds, season: Int): List<SimklIdResolver.SameShowEntry> {
    val own = SimklIdResolver.SameShowEntry(base.simklId, base.anilist, base.mal, base.kitsu)
    val start = (season - 2).coerceIn(0, base.sameShow.size)
    val others = base.sameShow.drop(start) + base.sameShow.take(start).asReversed()
    return if (base.tvdbSeasons.isEmpty() || season in base.tvdbSeasons) listOf(own) + others else others + own
}

/** Simkl sends plain season numbers; it used to send one object per season with the entry it belongs to. */
internal fun mappedTvdbSeasons(details: JSONObject, simklId: Long): Set<Int> {
    val seasons = details.optJSONArray("mapped_tvdb_seasons") ?: return emptySet()
    return (0 until seasons.length()).map { index ->
        val entry = seasons.optJSONObject(index) ?: return@map seasons.optInt(index)
        if (entry.optLong("simkl_id") == simklId) entry.optInt("tvdb_season") else 0
    }.filter { it > 0 }.toSet()
}

internal fun sameShowEntries(details: JSONObject): List<SimklIdResolver.SameShowEntry> {
    val own = details.optJSONObject("ids") ?: return emptyList()
    val relations = details.optJSONArray("relations") ?: return emptyList()
    return (0 until relations.length()).mapNotNull { index ->
        val relation = relations.optJSONObject(index) ?: return@mapNotNull null
        val ids = relation.optJSONObject("ids") ?: return@mapNotNull null
        val sameShow = listOf("tvdb", "imdb").any { key -> own.optString(key).isNotBlank() && own.optString(key) == ids.optString(key) }
        val simklId = ids.optLong("simkl", -1L).takeIf { it > 0 } ?: return@mapNotNull null
        fun id(key: String) = ids.optString(key).takeIf { it.isNotBlank() && it != "null" }
        val anilist = id("anilist") ?: return@mapNotNull null
        if (!sameShow) return@mapNotNull null
        relation.optInt("year", Int.MAX_VALUE) to SimklIdResolver.SameShowEntry(simklId, anilist, id("mal"), id("kitsu"))
    }.sortedBy { it.first }.map { it.second }.distinct()
}
