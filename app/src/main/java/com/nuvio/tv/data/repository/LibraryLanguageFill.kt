package com.nuvio.tv.data.repository

import android.content.Context
import com.nuvio.tv.core.tmdb.TmdbMetadataService
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.core.tracking.TrackingProviderId
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.LibraryEntry
import com.nuvio.tv.domain.model.TmdbSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** A title's name and poster in one language; [poster] only when TMDB has a poster in that language. */
@Serializable
data class LibraryTitleNames(val title: String? = null, val poster: String? = null)

/** Looks up one title's names; empty names when TMDB has none, null when the lookup failed. */
fun interface LibraryTitleLookup {
    suspend fun names(target: LibraryGenreTarget, language: String): LibraryTitleNames?
}

data class LibraryLanguageFillSettings(val language: String, val enabled: Boolean)

interface LibraryTitleStore {
    val isLoaded: Boolean
    suspend fun load()

    /** Names stored for [key], however old, or null when never looked up. */
    fun get(key: String): LibraryTitleNames?

    /** Never looked up, or due for another look. */
    fun due(key: String): Boolean
    fun put(key: String, names: LibraryTitleNames)
}

/**
 * Tracker libraries (Trakt, Simkl, MDBList, WeTrakr) carry their own titles and posters, usually in English. With TMDB
 * on and a language other than English, each title shows TMDB's name in that language and a poster made for it, where
 * TMDB has them; anything missing keeps the tracker's own. Display only: the tracker's data and lists are untouched.
 * Looked up once per title, only while the Library is on screen, and kept on disk.
 */
@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryLanguageFill internal constructor(
    private val lookup: LibraryTitleLookup,
    private val store: LibraryTitleStore,
    private val settings: Flow<LibraryLanguageFillSettings>,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val startDelayMs: Long = START_DELAY_MS,
    private val now: () -> Long = System::currentTimeMillis
) {
    @Inject
    constructor(
        tmdbMetadataService: TmdbMetadataService,
        tmdbService: TmdbService,
        tmdbSettingsDataStore: TmdbSettingsDataStore,
        @ApplicationContext context: Context
    ) : this(
        lookup = TmdbLibraryTitleLookup(tmdbMetadataService, tmdbService),
        store = FileLibraryTitleStore(File(context.filesDir, "library_titles")),
        settings = tmdbSettingsDataStore.settings.map(::fillSettings)
    )

    private val permits = Semaphore(MAX_CONCURRENT_LOOKUPS)
    private val screenVisible = MutableStateFlow(false)
    private val settled = ConcurrentHashMap.newKeySet<String>()
    @Volatile
    private var pausedUntil = 0L

    fun setScreenVisible(visible: Boolean) {
        screenVisible.value = visible
    }

    fun fill(items: Flow<List<LibraryEntry>>): Flow<List<LibraryEntry>> =
        combine(items, settings.distinctUntilChanged(), ::Pair).transformLatest { (entries, current) ->
            if (!current.enabled) {
                emit(entries)
                return@transformLatest
            }
            val language = current.language
            val targets = entries.mapNotNull { it.titleTarget() }.associateBy { cacheKey(language, it) }
            if (!store.isLoaded && targets.isNotEmpty()) {
                emit(entries.withNames(language))
                store.load()
            }
            emit(entries.withNames(language))
            val missing = targets.filterKeys { key -> store.due(key) && key !in settled }.toList()
            if (missing.isEmpty() || now() < pausedUntil) return@transformLatest
            screenVisible.first { it }
            delay(startDelayMs)
            var lastEmitAt = now()
            var pending = false
            for (chunk in missing.chunked(EMIT_EVERY)) {
                val results = coroutineScope {
                    chunk.map { (key, target) ->
                        async {
                            permits.withPermit {
                                screenVisible.first { it }
                                lookupOne(target, key, language)
                            }
                        }
                    }.awaitAll()
                }
                if (results.any { it }) pending = true
                if (pending && now() - lastEmitAt >= MIN_EMIT_INTERVAL_MS) {
                    emit(entries.withNames(language))
                    pending = false
                    lastEmitAt = now()
                }
                if (results.none { it } && chunk.size >= FAILURE_PAUSE_MIN_CHUNK) {
                    pausedUntil = now() + FAILURE_PAUSE_MS
                    break
                }
            }
            if (pending) emit(entries.withNames(language))
        }.distinctUntilChanged().flowOn(dispatcher)

    private suspend fun lookupOne(target: LibraryGenreTarget, key: String, language: String): Boolean {
        val names = try {
            lookup.names(target, language)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
        settled += key
        if (names == null) return false
        store.put(key, LibraryTitleNames(names.title?.trim()?.takeIf(String::isNotEmpty), names.poster?.takeIf(String::isNotBlank)))
        return true
    }

    private fun List<LibraryEntry>.withNames(language: String): List<LibraryEntry> = map { entry ->
        val names = entry.titleTarget()?.let { store.get(cacheKey(language, it)) } ?: return@map entry
        val title = names.title ?: entry.name
        val poster = names.poster ?: entry.poster
        if (title == entry.name && poster == entry.poster) return@map entry
        // The tracker's own poster stays the fallback when TMDB's does not load.
        entry.copy(name = title, poster = poster, rawPosterUrl = entry.rawPosterUrl ?: entry.poster)
    }

    private fun cacheKey(language: String, target: LibraryGenreTarget) = "${language.trim()}|${target.key}"

    companion object {
        internal const val MAX_CONCURRENT_LOOKUPS = 4
        internal const val EMIT_EVERY = 40
        internal const val MIN_EMIT_INTERVAL_MS = 2_000L
        internal const val START_DELAY_MS = 1_500L
        internal const val FAILURE_PAUSE_MS = 10L * 60L * 1000L
        private const val FAILURE_PAUSE_MIN_CHUNK = 4
        private val FILLED_PROVIDERS = setOf(
            TrackingProviderId.TRAKT.storageId,
            TrackingProviderId.SIMKL.storageId,
            TrackingProviderId.MDBLIST.storageId,
            TrackingProviderId.WETRAKR.storageId
        )

        /** Only with TMDB on and a language other than English: English titles are what the trackers send already. */
        internal fun fillSettings(settings: TmdbSettings) = LibraryLanguageFillSettings(
            language = settings.language,
            enabled = settings.enabled && !isEnglish(settings.language)
        )

        internal fun isEnglish(language: String): Boolean =
            language.trim().replace('_', '-').substringBefore('-').lowercase(Locale.ROOT).let { it.isEmpty() || it == "en" }

        internal fun LibraryEntry.titleTarget(): LibraryGenreTarget? {
            if (trackingProviderId !in FILLED_PROVIDERS) return null
            val kind = when (type) {
                "movie" -> "movie"
                "series", "tv" -> "series"
                else -> return null
            }
            val tmdb = tmdbId?.takeIf { it > 0 }
                ?: id.removePrefix("tmdb:").takeIf { id.startsWith("tmdb:") }?.substringBefore(':')?.toIntOrNull()
            val imdb = (imdbId ?: id.takeIf { it.startsWith("tt") })?.substringBefore(':')?.takeIf { it.startsWith("tt") }
            if (tmdb == null && imdb == null) return null
            return LibraryGenreTarget(kind, tmdb, imdb)
        }
    }
}

internal class TmdbLibraryTitleLookup(
    private val metadata: TmdbMetadataService,
    private val ids: TmdbService
) : LibraryTitleLookup {
    override suspend fun names(target: LibraryGenreTarget, language: String): LibraryTitleNames? {
        val tmdbId = target.tmdbId ?: target.imdbId?.let { ids.imdbToTmdb(it, target.type) } ?: return null
        val type = if (target.type == "movie") ContentType.MOVIE else ContentType.SERIES
        return metadata.fetchLocalizedNames(tmdbId, type, language)?.let { LibraryTitleNames(it.first, it.second) }
    }
}

@Serializable
internal data class StoredLibraryTitle(val names: LibraryTitleNames, val storedAt: Long = 0)

internal class FileLibraryTitleStore(
    private val directory: File,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis
) : LibraryTitleStore {
    private val entries = ConcurrentHashMap<String, StoredLibraryTitle>()
    private val mutex = Mutex()
    @Volatile
    override var isLoaded = false
        private set
    private var saveJob: Job? = null

    private val file get() = File(directory, "titles_v1.json")

    override suspend fun load() {
        if (isLoaded) return
        mutex.withLock {
            if (isLoaded) return
            withContext(ioDispatcher) {
                runCatching {
                    if (file.exists()) {
                        JSON.decodeFromString(SERIALIZER, file.readText()).forEach { (key, stored) -> entries.putIfAbsent(key, stored) }
                    }
                }
            }
            isLoaded = true
        }
    }

    override fun get(key: String): LibraryTitleNames? = entries[key]?.takeUnless(::expired)?.names

    override fun due(key: String): Boolean {
        val stored = entries[key] ?: return true
        val age = now() - stored.storedAt
        return when {
            // TMDB data is never kept longer than six months.
            expired(stored) -> true
            // Nothing in this language yet: asked again a week later, as translations and posters get added.
            stored.names.title == null && stored.names.poster == null -> age !in 0 until EMPTY_RETRY_MS
            // No poster in this language: asked again after a month, for one added since.
            stored.names.poster == null -> age !in 0 until NO_POSTER_RETRY_MS
            else -> false
        }
    }

    private fun expired(stored: StoredLibraryTitle): Boolean = now() - stored.storedAt !in 0 until MAX_AGE_MS

    override fun put(key: String, names: LibraryTitleNames) {
        entries[key] = StoredLibraryTitle(names, now())
        synchronized(this) {
            saveJob?.cancel()
            saveJob = scope.launch {
                delay(SAVE_DEBOUNCE_MS)
                save()
            }
        }
    }

    internal suspend fun save() = mutex.withLock {
        withContext(ioDispatcher) {
            runCatching {
                directory.mkdirs()
                val snapshot = entries.entries.filterNot { expired(it.value) }.take(MAX_ENTRIES).associate { it.key to it.value }
                val tmp = File(directory, "${file.name}.tmp")
                tmp.writeText(JSON.encodeToString(SERIALIZER, snapshot))
                if (!tmp.renameTo(file)) {
                    tmp.copyTo(file, overwrite = true)
                    tmp.delete()
                }
            }
        }
    }

    private companion object {
        const val SAVE_DEBOUNCE_MS = 2_000L
        const val EMPTY_RETRY_MS = 7L * 24L * 60L * 60L * 1000L
        const val NO_POSTER_RETRY_MS = 30L * 24L * 60L * 60L * 1000L
        const val MAX_AGE_MS = 180L * 24L * 60L * 60L * 1000L
        const val MAX_ENTRIES = 20_000
        val JSON = Json { ignoreUnknownKeys = true }
        val SERIALIZER = MapSerializer(String.serializer(), StoredLibraryTitle.serializer())
    }
}
