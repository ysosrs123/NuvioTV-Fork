package com.nuvio.tv.core.scout

import android.content.Context
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.local.ScoutStore
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.ScoutPick
import com.nuvio.tv.domain.repository.MetaRepository
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

private const val LANES = 4
private const val LOOKUP_BUDGET_MS = 20_000L
private const val SHOW_EVERY_MS = 15_000L
private const val RETRY_AFTER_MS = 10L * 60 * 1000
private const val KEPT_TITLES = 1_500

/** Home listens again half a second after its rows change; art found in between is still told, once. */
private const val LATE_LISTENER_MS = 5_000L

/** One title's name and pictures from the viewer's metadata add-on; all null when the add-on has none. */
@JsonClass(generateAdapter = true)
data class ScoutOwnArt(
    val at: Long,
    val name: String? = null,
    val poster: String? = null,
    val background: String? = null,
    val logo: String? = null
) {
    val isEmpty: Boolean get() = name == null && poster == null && background == null && logo == null

    /** Old art keeps showing while it is asked for again; "has none" is asked again sooner. */
    fun isStale(now: Long): Boolean = now - at > (if (isEmpty) DAY_MS else 7 * DAY_MS) || at > now

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}

internal fun scoutOwnArtKey(source: String, tmdbId: Int, tv: Boolean) = "$source|${if (tv) "tv" else "movie"}:$tmdbId"

internal fun ScoutPick.withOwnArt(art: ScoutOwnArt?): ScoutPick =
    if (art == null) this else copy(name = art.name ?: name, poster = art.poster ?: poster, backdrop = art.background ?: backdrop)

/**
 * "Titles and artwork: My add-ons first". A row shows TMDB's art at once; what the add-on has for its titles is looked
 * up behind it, a few at a time, kept on disk, and the row is then read again.
 */
@Singleton
class ScoutAddonArt @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: ScoutStore,
    private val tmdbService: TmdbService,
    private val metaRepository: dagger.Lazy<MetaRepository>
) {
    private data class Wanted(val key: String, val tmdbId: Int, val tv: Boolean, val imdb: String?)

    private val adapter = Moshi.Builder().build().adapter<Map<String, ScoutOwnArt>>(
        Types.newParameterizedType(Map::class.java, String::class.java, ScoutOwnArt::class.java)
    )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val fileLock = Any()
    private var kept: LinkedHashMap<String, ScoutOwnArt>? = null
    private val waiting = LinkedHashMap<String, Wanted>()
    private val failedAt = HashMap<String, Long>()
    private var working = false
    private val found = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    @Volatile
    private var foundAtNs: Long? = null
    internal var nanoClock: () -> Long = System::nanoTime

    /** New art came in, or the choice was changed: rows with Scout titles read themselves again. */
    val changes: Flow<Unit> =
        merge(found.onSubscription { if (foundJustNow()) emit(Unit) }, store.profile.map { it.settings.addonArtwork }.distinctUntilChanged().drop(1).map { })

    private fun foundJustNow(): Boolean = foundAtNs?.let { nanoClock() - it < LATE_LISTENER_MS * 1_000_000 } == true

    private fun tellFound() {
        foundAtNs = nanoClock()
        found.tryEmit(Unit)
    }

    suspend fun isOn(): Boolean = store.profile.first().settings.addonArtwork

    suspend fun forItems(items: List<MetaPreview>): List<MetaPreview> {
        if (items.isEmpty() || !isOn()) return items
        val art = lookUp(items) { item ->
            item.id.takeIf { it.startsWith("tmdb:") }?.removePrefix("tmdb:")?.toIntOrNull()?.let { Triple(it, item.apiType != "movie", item.imdbId) }
        }
        return items.mapIndexed { index, item ->
            val own = art[index] ?: return@mapIndexed item
            item.withChosenArt(null, own.poster, own.background, own.logo, name = own.name)
        }
    }

    suspend fun forPicks(picks: List<ScoutPick>): List<ScoutPick> {
        if (picks.isEmpty() || !isOn()) return picks
        val art = lookUp(picks) { Triple(it.tmdbId, it.tv, null) }
        return picks.mapIndexed { index, pick -> pick.withOwnArt(art[index]) }
    }

    /** The add-on's logo for a title whose art is already here. */
    suspend fun logoFor(pick: ScoutPick): String? =
        if (!isOn()) null else lookUp(listOf(pick)) { Triple(it.tmdbId, it.tv, null) }.first()?.logo

    private suspend fun <T> lookUp(titles: List<T>, idOf: (T) -> Triple<Int, Boolean, String?>?): List<ScoutOwnArt?> = withContext(Dispatchers.IO) {
        val ids = titles.map(idOf)
        val sources = ids.mapNotNull { it?.second }.distinct().associateWith { tv ->
            metaRepository.get().primaryMetaAddonKey(if (tv) "series" else "movie")?.hashCode()?.toString(16)
        }
        val now = System.currentTimeMillis()
        val result = synchronized(lock) {
            val known = kept ?: read().also { kept = it }
            ids.map { id ->
                val source = id?.let { sources[it.second] } ?: return@map null
                val key = scoutOwnArtKey(source, id.first, id.second)
                val art = known[key]
                if ((art == null || art.isStale(now)) && now - (failedAt[key] ?: 0L) > RETRY_AFTER_MS) {
                    waiting[key] = Wanted(key, id.first, id.second, id.third)
                }
                art
            }
        }
        start()
        result
    }

    private fun start() {
        synchronized(lock) {
            if (working || waiting.isEmpty()) return
            working = true
        }
        scope.launch {
            var news = false
            var shownAt = System.currentTimeMillis()
            while (true) {
                // Whole add-on answers are heavy: none start while a film is open.
                PlayerSessionTracker.isSessionOpen.first { open -> !open }
                val batch = synchronized(lock) {
                    waiting.values.take(LANES).onEach { waiting.remove(it.key) }.also { if (it.isEmpty()) working = false }
                }
                if (batch.isEmpty()) break
                val got = coroutineScope {
                    batch.map { wanted -> wanted to lookUpInto(this, wanted) }
                }
                val now = System.currentTimeMillis()
                synchronized(lock) {
                    val known = kept ?: LinkedHashMap<String, ScoutOwnArt>().also { kept = it }
                    got.forEach { (wanted, job) ->
                        val art = job.value
                        if (art == null) {
                            failedAt[wanted.key] = now
                        } else {
                            val before = known.remove(wanted.key)
                            known[wanted.key] = art
                            if (before?.copy(at = art.at) != art && !(before == null && art.isEmpty)) news = true
                        }
                    }
                    while (known.size > KEPT_TITLES) known.remove(known.keys.first())
                }
                if (news && now - shownAt >= SHOW_EVERY_MS) {
                    news = false
                    shownAt = now
                    tellFound()
                }
            }
            save()
            if (news) tellFound()
        }
    }

    private class Slot { @Volatile var value: ScoutOwnArt? = null }

    private fun lookUpInto(scope: CoroutineScope, wanted: Wanted): Slot = Slot().also { slot ->
        scope.launch {
            slot.value = try {
                withTimeoutOrNull(LOOKUP_BUDGET_MS) { ask(wanted) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }

    private suspend fun ask(wanted: Wanted): ScoutOwnArt? {
        val type = if (wanted.tv) "series" else "movie"
        val none = ScoutOwnArt(System.currentTimeMillis())
        val imdb = wanted.imdb ?: tmdbService.tmdbToImdb(wanted.tmdbId, type)
            ?: return none.takeIf { tmdbService.hasNoImdbId(wanted.tmdbId, type) }
        val answer = metaRepository.get().getMetaFromPrimaryAddon(type, imdb).first { it !is NetworkResult.Loading }
        val meta = (answer as? NetworkResult.Success)?.data
            ?: return none.takeIf { (answer as? NetworkResult.Error)?.code == NetworkResult.META_NOT_FOUND_CODE }
        fun String?.orNone() = this?.trim()?.takeIf { it.isNotEmpty() }
        return ScoutOwnArt(System.currentTimeMillis(), meta.name.orNone(), meta.poster.orNone(), meta.background.orNone(), meta.logo.orNone())
    }

    private fun file() = File(context.filesDir, "scout/addon_art.json")

    private fun read(): LinkedHashMap<String, ScoutOwnArt> =
        LinkedHashMap(runCatching { adapter.fromJson(file().readText()).orEmpty() }.getOrDefault(emptyMap()))

    private fun save() = synchronized(fileLock) {
        val snapshot = synchronized(lock) { kept?.let { LinkedHashMap(it) } } ?: return@synchronized
        runCatching {
            val file = file().apply { parentFile?.mkdirs() }
            val next = File(file.path + ".tmp").apply { writeText(adapter.toJson(snapshot)) }
            if (!next.renameTo(file)) {
                file.delete()
                next.renameTo(file)
            }
        }
        Unit
    }
}
