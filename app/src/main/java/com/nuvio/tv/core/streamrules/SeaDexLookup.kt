package com.nuvio.tv.core.streamrules

import android.os.SystemClock
import com.nuvio.tv.data.repository.SimklIdResolver
import com.nuvio.tv.data.repository.findEpisodeEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What SeaDex lists for the titles a stream is being chosen for. [known] never waits; [ask] looks a title up in the
 * background once, and [arrived] fires when that brought something a list can use.
 */
@Singleton
class SeaDexLookup @Inject constructor(
    private val ids: SimklIdResolver,
    private val client: SeaDexClient
) {
    internal var scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    internal var clock: () -> Long = SystemClock::elapsedRealtime

    private class Kept(val best: BestReleases?, val atMs: Long)
    private data class TitleId(val source: String, val id: String, val oneEntry: Boolean)

    /** A show's AniList entries: [whole] when there is only one, else by season and episode. */
    private class Entries(val whole: Long?, val episodes: Map<Pair<Int, Int>, Long>)

    private val entries = ConcurrentHashMap<TitleId, Entries>()
    private val answers = ConcurrentHashMap<Long, Kept>()
    private val restUntilMs = ConcurrentHashMap<String, Long>()
    private val asking = ConcurrentHashMap.newKeySet<String>()

    private val _arrived = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val arrived: SharedFlow<Unit> = _arrived.asSharedFlow()

    fun known(title: TitleRef): BestReleases? = anilistOf(title)?.let { answers[it] }?.best

    fun ask(title: TitleRef) {
        if (!title.anime) return
        val id = idOf(title) ?: return
        val now = clock()
        if (anilistOf(title)?.let { answers[it] }?.let { now - it.atMs < ANSWER_KEPT_MS } == true) return
        val key = "${id.source}:${id.id}|${title.season}|${title.episode}"
        if ((restUntilMs[key] ?: 0L) > now || !asking.add(key)) return
        scope.launch {
            try {
                val before = known(title)
                val settled = withTimeoutOrNull(DEADLINE_MS) { load(title) } == true
                restUntilMs[key] = clock() + if (settled) ANSWER_KEPT_MS else RETRY_AFTER_MS
                val after = known(title)
                if (after != null && after != before) _arrived.emit(Unit)
            } finally {
                asking.remove(key)
            }
        }
    }

    /** True once it is settled what SeaDex lists for the title, also when that is nothing. */
    internal suspend fun load(title: TitleRef): Boolean {
        val id = idOf(title) ?: return true
        trim()
        val anilist = anilistOf(title) ?: when (val found = resolve(id, title)) {
            is Found.Entry -> found.anilist
            Found.NotAnime -> return true
            Found.Unknown -> return false
        }
        val answer = client.bestFor(anilist) ?: return false
        answers[anilist] = Kept(answer.best, clock())
        return true
    }

    private sealed interface Found {
        data class Entry(val anilist: Long) : Found
        data object NotAnime : Found
        data object Unknown : Found
    }

    private suspend fun resolve(id: TitleId, title: TitleRef): Found {
        val base = ids.resolveIds(id.source, id.id, title.type.takeIf { id.source == "tmdb" }) ?: return Found.Unknown
        if (base.type != "anime") return Found.NotAnime
        val own = base.anilist?.toLongOrNull()
        val season = title.season
        val episode = title.episode
        if (id.oneEntry || base.animeType == "movie" || title.type.equals("movie", ignoreCase = true)) {
            own ?: return Found.Unknown
            entries[id] = Entries(own, emptyMap())
            return Found.Entry(own)
        }
        if (season == null || episode == null) return Found.Unknown
        val search = ids.findEpisodeEntry(base, season, episode) { entry, mapping ->
            val anilist = entry.anilist?.toLongOrNull() ?: return@findEpisodeEntry
            val covered = mapping.associate { (it.tvdbSeason to it.tvdbEpisode) to anilist }
            entries[id] = Entries(null, entries[id]?.episodes.orEmpty() + covered)
        }
        search.entry?.let { entry -> return entry.anilist?.toLongOrNull()?.let { Found.Entry(it) } ?: Found.Unknown }
        // Without any episode numbers to go by, only a first season with no others is certain to be this entry.
        if (search.anyMapped || own == null || season != 1 || base.sameShow.isNotEmpty()) return Found.Unknown
        entries[id] = Entries(own, emptyMap())
        return Found.Entry(own)
    }

    private fun anilistOf(title: TitleRef): Long? {
        val id = idOf(title) ?: return null
        if (id.source == "anilist") return id.id.toLongOrNull()
        val known = entries[id] ?: return null
        val season = title.season ?: return known.whole
        return known.episodes[season to (title.episode ?: return known.whole)] ?: known.whole
    }

    private fun trim() {
        if (entries.size > MAX_KEPT) entries.clear()
        if (answers.size > MAX_KEPT) answers.clear()
        if (restUntilMs.size > MAX_KEPT) restUntilMs.clear()
    }

    private companion object {
        const val DEADLINE_MS = 8_000L
        const val RETRY_AFTER_MS = 10 * 60_000L
        const val ANSWER_KEPT_MS = 24 * 60 * 60_000L
        const val MAX_KEPT = 100

        /** Anime catalogues number each season as a title of its own, so their id already names the entry. */
        val ENTRY_ID = Regex("^(kitsu|mal|anilist|anidb):(\\d+)", RegexOption.IGNORE_CASE)
        val IMDB_ID = Regex("^(tt\\d+)")
        val SHOW_ID = Regex("^(tmdb|tvdb):(?:(?:tv|movie|series):)?(\\d+)", RegexOption.IGNORE_CASE)

        fun idOf(title: TitleRef): TitleId? {
            val raw = listOfNotNull(title.videoId, title.contentId).map { it.trim() }
            raw.firstNotNullOfOrNull { ENTRY_ID.find(it) }?.let { return TitleId(it.groupValues[1].lowercase(), it.groupValues[2], true) }
            raw.firstNotNullOfOrNull { IMDB_ID.find(it) }?.let { return TitleId("imdb", it.groupValues[1], false) }
            return raw.firstNotNullOfOrNull { SHOW_ID.find(it) }?.let { TitleId(it.groupValues[1].lowercase(), it.groupValues[2], false) }
        }
    }
}
