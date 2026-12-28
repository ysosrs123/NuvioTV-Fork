package com.nuvio.tv.livetv.ondemand

import android.util.Log
import com.nuvio.tv.livetv.data.StalkerPortalClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlinx.coroutines.runBlocking
import com.nuvio.tv.livetv.data.LiveTvPreferences
import com.nuvio.tv.livetv.data.XtreamCatalogException
import com.nuvio.tv.livetv.data.readXtreamCatalog
import com.nuvio.tv.livetv.data.LiveTvRepository
import com.nuvio.tv.livetv.model.PlaylistSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import android.os.SystemClock
import com.nuvio.tv.core.util.parseEpisodeReleaseLocalDate
import java.time.ZoneOffset
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/** What the provider reports about the file itself (from its own media scan). */
data class VodTech(
    val width: Int?,
    val height: Int?,
    val videoCodec: String?,
    val fps: Double?,
    val hdr: String?,
    val audioCodec: String?,
    val channels: Int?,
    val language: String?,
    val bitrateKbps: Int?,
    val durationSecs: Int?,
    val languageCode: String? = null
) {
    /** "4K", "1080p", "720p" or "SD". */
    val quality: String?
        get() {
            val h = height ?: return null
            val w = width ?: 0
            return when {
                h >= 1600 || w >= 3200 -> "4K"
                h >= 1000 || w >= 1800 -> "1080p"
                h >= 700 || w >= 1200 -> "720p"
                h > 0 -> "SD"
                else -> null
            }
        }

    /** Size worked out from bitrate × length (providers rarely give the file size). */
    val estimatedBytes: Long?
        get() {
            val br = bitrateKbps ?: return null
            val d = durationSecs ?: return null
            if (br <= 0 || d <= 0) return null
            return br.toLong() * 1000L / 8L * d
        }
}

/** One episode of a provider series, ready to play. */
data class VodEpisode(
    val season: Int,
    val episode: Int,
    val id: String,
    val ext: String,
    val title: String,
    val plot: String?,
    val image: String?,
    val url: String,
    val tech: VodTech? = null,
    val imdbId: String? = null,
    val tmdbId: Long? = null,
    val tvdbId: Long? = null,
    val portalCoordinates: Boolean = false,
    val airDate: LocalDate? = null
)

/** What the provider says about a movie or series (for the fallback detail screen). */
data class VodInfo(
    val plot: String?,
    val cover: String?,
    val backdrop: String?,
    val genre: String?,
    val releaseDate: String?,
    val durationText: String?,
    val episodes: List<VodEpisode> = emptyList(),
    val tech: VodTech? = null,
    val tmdbId: String? = null,
    val imdbId: String? = null
)

data class OnDemandStatus(val loading: Boolean = false, val message: String? = null)

/**
 * Imports movies and series from Xtream logins that have "Import movies & series" on, keeps them
 * in [OnDemandDatabase], and turns them into playable links, including the "Watch On Demand"
 * streams that appear on Nuvio's own movie and episode screens.
 */
@Singleton
class OnDemandRepository @Inject constructor(
    private val db: OnDemandDatabase,
    private val prefs: LiveTvPreferences,
    portal: StalkerPortalClient = StalkerPortalClient(),
    disk: com.nuvio.tv.data.cache.LookupDisk? = null
) {
    private val stalker = StalkerVod(portal)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        // Big catalogs (100,000+ titles) on slow panels can take a long time to send.
        .callTimeout(40, TimeUnit.MINUTES)
        .build()

    private val _hasContent = MutableStateFlow(false)
    /** True when at least one provider's movies or series are imported (shows the menu item). */
    val hasContent: StateFlow<Boolean> = _hasContent.asStateFlow()

    private val _version = MutableStateFlow(0)
    /** Goes up after every import, so screens reload. */
    val version: StateFlow<Int> = _version.asStateFlow()

    private val _genreUpdates = MutableStateFlow(0)
    /** Goes up as background genre lookups add genres (the genre list refreshes, nothing else). */
    val genreUpdates: StateFlow<Int> = _genreUpdates.asStateFlow()

    private val _genreProgress = MutableStateFlow<String?>(null)
    /** "Adding genres… 12,400 to go", shown in settings while it runs. */
    val genreProgress: StateFlow<String?> = _genreProgress.asStateFlow()

    private var genreJob: kotlinx.coroutines.Job? = null

    private val _status = MutableStateFlow(OnDemandStatus())
    val status: StateFlow<OnDemandStatus> = _status.asStateFlow()

    private val detailHttp = http.newBuilder().readTimeout(20, TimeUnit.SECONDS).callTimeout(30, TimeUnit.SECONDS).build()
    private val prefixMutex = Mutex()
    private var prefixesReady = false
    // Holders and waiters retain their mutex. Once idle, an old detail key can be reclaimed.
    private val infoLocks = com.google.common.collect.MapMaker().weakValues().makeMap<String, Mutex>()
    private val detailRequests = kotlinx.coroutines.sync.Semaphore(4)
    private class CachedInfo(val info: VodInfo, val fetchedAt: Long = SystemClock.elapsedRealtime())
    private val infoDisk = disk?.let(::VodInfoDiskCache)
    private val infoCache = com.nuvio.tv.livetv.data.boundedCache<String, CachedInfo>(12)
    private val artworkGate = kotlinx.coroutines.sync.Semaphore(2)
    private val artworkAttempts = ConcurrentHashMap<String, Long>()
    private val artworkInFlight = ConcurrentHashMap.newKeySet<Triple<String, VodKind, String>>()
    private val _artworkUpdates = kotlinx.coroutines.flow.MutableSharedFlow<Map<String, String?>>(extraBufferCapacity = 16)
    val artworkUpdates: kotlinx.coroutines.flow.SharedFlow<Map<String, String?>> = _artworkUpdates
    fun requestArtwork(items: List<VodItem>) = queueArtwork(items)
    /** The last import problem, shown in settings (cleared by a clean import). */
    @Volatile private var lastProblem: String? = null

    /** Each login's own last problem (by playlist id), so one login's success or failure doesn't hide another's. */
    private val problemByPlaylist = java.util.concurrent.ConcurrentHashMap<String, String>()
    private var started = false

    /** Settings needs only existence, not library loading, maintenance or imports. */
    suspend fun checkContent() = withContext(Dispatchers.IO) {
        _hasContent.value = runCatching { db.hasAny() }.getOrDefault(_hasContent.value)
    }

    @Synchronized
    fun start() {
        if (started) return
        started = true
        // Start-up upkeep and the automatic catalog check: low priority, out of the screen's way.
        scope.launch(com.nuvio.tv.livetv.data.BackgroundWork.quiet) {
            // A failed check (database busy) keeps the current answer instead of hiding On Demand.
            _hasContent.value = runCatching { db.hasAny() }.getOrDefault(_hasContent.value)
            // The heavier work below waits a little, so it never competes with Nuvio's own
            // start-up (Continue watching looks up each title's details with a short time limit;
            // a busy box made those lookups miss, leaving the home hero without year, genres
            // and description).
            kotlinx.coroutines.delay(START_DELAY_MS)
            // Release years for titles imported before years were read from their names.
            runCatching { db.fillMissingYears() }
            // Space freed since last time (a playlist removed, smaller catalogs) back to the box.
            com.nuvio.tv.livetv.data.BackgroundWork.awaitIdle()
            runCatching { db.compact() }
            // Learn each provider's title tags (for catalogs imported before this existed).
            runCatching {
                db.loadPrefixes()
                prefs.playlists.first().filter { it.supportsVod && it.importVod }.forEach { pl ->
                    if (!db.hasLearnedPrefixes(pl.id)) db.learnPrefixes(pl.id)
                }
                _version.value++
            }
            refresh(force = false)
        }
        // A login with movies and series that arrives or is switched on later (from Google Drive
        // sync or a restore, which used to leave On Demand empty until "Update now" or a restart):
        // import it straight away. One that's gone is dropped the same way.
        scope.launch {
            prefs.playlists
                .map { list -> list.filter { it.enabled && it.supportsVod && it.importVod }.map { it.id + it.vodImportPolicy() + if (it.isM3u) db.m3u.revision(it) else "" }.toSet() }
                .distinctUntilChanged()
                .drop(1)
                .collect { refreshSoon() }
        }
    }

    /** Imports new providers and drops ones that were turned off (no re-download of the rest). */
    fun refreshSoon() {
        scope.launch(com.nuvio.tv.livetv.data.BackgroundWork.quiet) { kotlinx.coroutines.delay(1_500); refresh(force = false) }
    }

    fun refreshNow() {
        scope.launch { refresh(force = true) }
    }

    /** "Update now" on one login: re-imports just that provider's movies and series. */
    fun refreshNow(playlistId: String) {
        scope.launch { kotlinx.coroutines.delay(500); refresh(force = true, onlyId = playlistId) }
    }

    /**
     * Imports providers that are due (or all, when [force]); drops ones that were turned off.
     * With [onlyId], only that provider is imported (the others are kept as they are).
     */
    suspend fun refresh(force: Boolean, onlyId: String? = null) = mutex.withLock {
        val playlists = prefs.playlists.first().filter { it.enabled && it.supportsVod && it.importVod }
        val keep = playlists.map { it.id }.toSet()
        db.m3u.retain(playlists.filter(PlaylistSource::isM3u).mapTo(mutableSetOf()) { it.id })
        val dropped = runCatching { db.removeExcept(keep) }.getOrDefault(emptySet())
        try {
            for (source in playlists) if (db.configureImport(source)) prefs.setOnDemandImportTime(source.id, 0L)
        } catch (error: android.database.sqlite.SQLiteException) {
            Log.w(TAG, "Could not apply catalogue options: ${error.javaClass.simpleName}")
            _status.value = OnDemandStatus(false, "Couldn't apply import options. The existing catalogue was kept. Free some storage and try again.")
            return@withLock
        }
        // A provider switched off forgets when it was last imported, so switching it back on
        // imports it again straight away (it used to wait up to a day, with On Demand gone from
        // the menu in the meantime).
        dropped.forEach { prefs.setOnDemandImportTime(it, 0L) }
        val stamps = prefs.onDemandImportTimes()
        val now = System.currentTimeMillis()
        for (pl in playlists) {
            if (onlyId != null && pl.id != onlyId) continue
            val last = stamps[pl.id] ?: 0L
            if (!force && now - last < REFRESH_MS && !(pl.isM3u && db.m3u.due(pl))) continue
            // Automatic imports wait while a movie or episode is playing in Nuvio's player, and
            // while the guide is being built or Sports is finding channels.
            if (!force) com.nuvio.tv.livetv.data.BackgroundWork.awaitIdle()
            if (!force) com.nuvio.tv.livetv.data.BackgroundWork.awaitNoHeavy()
            _status.value = OnDemandStatus(true, "Importing movies and series from ${pl.name}…")
            lastProblem = null
            val m3uRevision = if (pl.isM3u) db.m3u.revision(pl) else null
            val prepared = runCatching {
                if (pl.isM3u) {
                    com.nuvio.tv.livetv.data.BackgroundWork.awaitIdle()
                    prepareM3u(pl)
                }
            }
            // Movies and series import separately, so a problem with one keeps the other.
            val movies = runCatching { if (pl.vodMovies) { prepared.getOrThrow(); importKind(pl, VodKind.MOVIE) } }
                .onFailure { Log.w(TAG, "Movies import failed: ${catalogProblem(it)}"); lastProblem = "Couldn't import movies from ${pl.name}: ${catalogProblem(it)}" }
            _version.value++
            if (!force) com.nuvio.tv.livetv.data.BackgroundWork.awaitIdle()
            if (!force) com.nuvio.tv.livetv.data.BackgroundWork.awaitNoHeavy()
            val series = runCatching { if (pl.vodSeries) { prepared.getOrThrow(); importKind(pl, VodKind.SERIES) } }
                .onFailure { Log.w(TAG, "Series import failed: ${catalogProblem(it)}"); lastProblem = "Couldn't import series from ${pl.name}: ${catalogProblem(it)}" }
            val ok = movies.isSuccess && series.isSuccess && lastProblem == null
            if (ok && m3uRevision != null) db.m3u.complete(pl, m3uRevision)
            lastProblem?.let { problemByPlaylist[pl.id] = it } ?: problemByPlaylist.remove(pl.id)
            // Success: next import in a day. Failure: try again in an hour, not on every start.
            prefs.setOnDemandImportTime(
                pl.id,
                if (ok) System.currentTimeMillis() else System.currentTimeMillis() - REFRESH_MS + 60 * 60 * 1000L
            )
            runCatching { db.learnPrefixes(pl.id) }
            _version.value++
        }
        _hasContent.value = runCatching { db.hasAny() }.getOrDefault(_hasContent.value)
        // A problem stays visible in Settings → Live TV → On Demand (no more silent failures).
        // Every login's problem, not only the last one imported.
        problemByPlaylist.keys.retainAll(keep)
        if (!com.nuvio.tv.livetv.data.BackgroundWork.isNuvioPlaying) runCatching { db.compact() }
        _status.value = OnDemandStatus(false, problemByPlaylist.values.joinToString("\n").ifBlank { null })
    }

    suspend fun maintainStorage(): Long = withContext(Dispatchers.IO) {
        mutex.withLock {
            com.nuvio.tv.livetv.data.BackgroundWork.awaitIdle()
            db.compact()
        }
    }
    suspend fun shrinkingNeedsSpace(): Boolean = withContext(Dispatchers.IO) { db.shrinkingNeedsSpace() }

    suspend fun importCategories(playlistId: String, kind: VodKind): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val stored = playlist(playlistId) ?: return@withContext emptyList()
        val source = if (stored.isM3u) db.m3u.login(stored)?.forCatalog(stored)
            ?: return@withContext db.m3u.categories(stored, kind) else stored
        if (source.isStalker) return@withContext stalker.categories(source, kind)
        val action = if (kind == VodKind.MOVIE) "get_vod_categories" else "get_series_categories"
        val result = ArrayList<Pair<String, String>>()
        readXtreamCatalog(getText("${source.xtreamApiUrl()}&action=$action", source.userAgent).reader(), "category_id") { fields ->
            result += fields.getValue("category_id") to fields["category_name"].orEmpty().ifBlank { "Other" }
        }
        result.distinctBy { it.first }
    }

    /**
     * No longer used: nothing in On Demand shows genres any more, so they're not looked up
     * (this used to run after every import, for every title). Kept for reference only.
     *
     * Fills in genres in the background from TMDB, using the TMDB
     * id most providers include for each title. Newest titles first, about 20 a second (well
     * within TMDB's limits), and each title only once. Runs while the app is open; picks up
     * where it left off next time.
     */
    fun startGenreFill() {
        if (genreJob?.isActive == true) return
        val key = com.nuvio.tv.BuildConfig.TMDB_API_KEY
        if (key.isBlank()) return
        // Low priority: it runs for a long time in the background, and mustn't slow the screen.
        genreJob = scope.launch(com.nuvio.tv.livetv.data.BackgroundWork.quiet) {
            var added = 0
            var shownOnce = false
            while (true) {
                val batch = runCatching { db.needingGenres(40) }.getOrDefault(emptyList())
                if (batch.isEmpty()) break
                kotlinx.coroutines.coroutineScope {
                    batch.chunked(10).map { part ->
                        async {
                            for (item in part) {
                                val genres = tmdbGenres(item, key)
                                runCatching { db.setGenre(item, genres.orEmpty()) }
                                if (!genres.isNullOrBlank()) added++
                                kotlinx.coroutines.delay(200) // 4 at a time × 5/s ≈ 20 a second
                            }
                        }
                    }.forEach { it.await() }
                }
                val left = runCatching { db.countNeedingGenres() }.getOrDefault(0)
                _genreProgress.value = if (left > 0) "Adding genres… ${"%,d".format(left)} to go" else null
                // Show the first genres soon after you switch to By genre, then every few hundred.
                if (added >= if (shownOnce) 400 else 40) { _genreUpdates.value++; added = 0; shownOnce = true }
            }
            _genreProgress.value = null
            _genreUpdates.value++
        }
    }

    /** "Action, Comedy" from TMDB for one title, "" if it has none, null if TMDB didn't answer. */
    private fun tmdbGenres(item: VodItem, key: String): String? {
        val id = item.tmdbId?.toIntOrNull() ?: return ""
        val path = if (item.kind == VodKind.SERIES) "tv" else "movie"
        return runCatching {
            val text = getText("https://api.themoviedb.org/3/$path/$id?api_key=$key&language=en-US", "")
            val arr = JSONObject(text).optJSONArray("genres") ?: return@runCatching ""
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("name")?.takeIf { n -> n.isNotBlank() } }
                .joinToString(", ")
        }.getOrElse { e ->
            // 404: TMDB doesn't know this id, so don't try again. Anything else: try next time.
            if (e.message?.contains("404") == true) "" else null
        }
    }

    private fun catalogBatchCommitted() {
        if (!_hasContent.value) {
            _hasContent.value = true
            _version.value++
        }
    }

    private suspend fun importPortal(pl: PlaylistSource, kind: VodKind) {
        val categories = stalker.categories(pl, kind)
        val selected = pl.vodCategories(kind == VodKind.SERIES)
        val included = categories.filter { selected == null || it.first in selected }
        // SQLite statements stay on the importing worker between asynchronous portal requests.
        val job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
        var problem: Exception? = null
        val saved = db.replace(pl.id, kind, included, onBatchCommitted = ::catalogBatchCommitted, requireUniqueIds = true) { emit ->
            try {
                runBlocking(job ?: kotlin.coroutines.EmptyCoroutineContext) {
                    for (category in selected?.sorted() ?: listOf(null)) {
                        stalker.catalog(pl, kind, category) { emit(it); true }
                    }
                }
                true
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (databaseError: android.database.sqlite.SQLiteException) {
                throw databaseError
            } catch (deferred: com.nuvio.tv.livetv.data.BackgroundWork.PlaybackDeferred) {
                throw deferred
            } catch (error: Exception) {
                problem = error
                false
            }
        }
        problem?.let { reportStop(pl, kind.key, saved, it); if (saved == 0) throw it }
    }

    private val probeHttp by lazy { detailHttp.newBuilder().followRedirects(false).followSslRedirects(false).build() }

    private suspend fun prepareM3u(pl: PlaylistSource) {
        val previous = db.m3u.login(pl)
        val accepted = db.m3u.acceptedLogin(pl) { candidate ->
            val source = candidate.forCatalog(pl)
            try {
                val response = JSONObject(getText(source.xtreamApiUrl(), pl.userAgent, probeHttp)).optJSONObject("user_info")
                response?.optInt("auth", 0) == 1
            } catch (error: java.io.IOException) {
                if (previous?.key() == candidate.key()) throw error
                false
            } catch (_: org.json.JSONException) { false }
              catch (_: IllegalStateException) { false }
        }
        db.m3u.rememberLogin(pl, accepted)
    }

    internal fun m3uProviderKey(pl: PlaylistSource): String? = db.m3u.login(pl)?.key()

    private fun importM3u(pl: PlaylistSource, kind: VodKind) {
        val provider = db.m3u.login(pl)?.forCatalog(pl)
        if (provider != null) {
            val previousProblem = lastProblem
            try {
                importKindInner(provider, kind)
                if (db.hasItems(pl.id, kind) || db.m3u.stamp(pl).isEmpty()) return
            } catch (error: Exception) {
                if (error is kotlinx.coroutines.CancellationException || error is android.database.sqlite.SQLiteException ||
                    error is com.nuvio.tv.livetv.data.BackgroundWork.PlaybackDeferred || db.m3u.stamp(pl).isEmpty()) throw error
                db.m3u.index(pl)
                if (db.m3u.categories(pl, kind).isEmpty()) throw error
                lastProblem = previousProblem
            }
        }
        db.m3u.index(pl)
        val selected = pl.vodCategories(kind == VodKind.SERIES)
        val categories = db.m3u.categories(pl, kind).filter { selected == null || it.first in selected }
        db.replace(pl.id, kind, categories, onBatchCommitted = ::catalogBatchCommitted) { emit ->
            db.m3u.items(pl, kind, emit)
            true
        }
    }

    private suspend fun importKind(pl: PlaylistSource, kind: VodKind) {
        val t0 = System.currentTimeMillis()
        try {
            var finished = false
            while (!finished) {
                com.nuvio.tv.livetv.data.BackgroundWork.awaitIdle()
                try {
                    when {
                        pl.isStalker -> importPortal(pl, kind)
                        pl.isM3u -> importM3u(pl, kind)
                        else -> importKindInner(pl, kind)
                    }
                    finished = true
                } catch (_: com.nuvio.tv.livetv.data.BackgroundWork.PlaybackDeferred) {
                    // replace() has closed statements, released its writer lock and retained committed batches.
                    // Re-reading after playback is safe: unchanged rows are recognised by their fingerprint.
                }
            }
        } finally {
            com.nuvio.tv.livetv.model.LiveTvLoadReport.add(
                "On Demand \"${pl.name}\": ${if (kind == VodKind.MOVIE) "movies" else "series"} import finished in ${(System.currentTimeMillis() - t0) / 1000} s"
            )
        }
    }

    private fun importKindInner(pl: PlaylistSource, kind: VodKind) {
        val api = pl.xtreamApiUrl()
        val catAction = if (kind == VodKind.MOVIE) "get_vod_categories" else "get_series_categories"
        val listAction = if (kind == VodKind.MOVIE) "get_vod_streams" else "get_series"
        val what = if (kind == VodKind.MOVIE) "movies" else "series"
        val categories = ArrayList<Pair<String, String>>()
        runCatching {
            val loaded = ArrayList<Pair<String, String>>()
            readXtreamCatalog(getText("$api&action=$catAction", pl.userAgent).reader(), "category_id") { c ->
                loaded += c.getValue("category_id") to c["category_name"].orEmpty().ifBlank { "Other" }
            }
            categories.addAll(loaded)
        }
        _status.value = OnDemandStatus(true, "Importing $what from ${pl.name}…")
        var n = 0
        fun progress() {
            if (++n % 500 == 0) _status.value = OnDemandStatus(true, "Importing $what from ${pl.name}… ${"%,d".format(n)}")
        }
        fun stored(item: VodItem) = if (pl.vodSourceOnly) item.copy(icon = null, genre = null) else item

        // An explicit import selection is separate from profile-specific hidden groups.
        val selected = pl.vodCategories(kind == VodKind.SERIES)
        if (selected != null) {
            val chosen = selected.sorted().map { id -> id to (categories.firstOrNull { it.first == id }?.second ?: "Other") }
            var problem: Throwable? = null
            val saved = db.replace(pl.id, kind, chosen, onBatchCommitted = ::catalogBatchCommitted) { emit ->
                for ((id, _) in chosen) {
                    streamItems(pl, kind, "$api&action=$listAction&category_id=${enc(id)}", onStop = { problem = it }) {
                        val entry = if (it.categoryId.isBlank()) it.copy(categoryId = id) else it
                        if (entry.categoryId in selected) { emit(stored(entry)); progress() }
                    }
                    if (problem != null) break
                }
                problem == null
            }
            problem?.let { reportStop(pl, what, saved, it); if (saved == 0) throw it }
            return
        }

        // 1. The whole list in one go (fastest).
        var stoppedEarly: Throwable? = null
        val saved = db.replace(pl.id, kind, categories, onBatchCommitted = ::catalogBatchCommitted) { emit ->
            streamItems(pl, kind, "$api&action=$listAction", onStop = { stoppedEarly = it }) {
                emit(stored(it)); progress()
            }
            stoppedEarly == null
        }
        com.nuvio.tv.livetv.model.LiveTvLoadReport.add(
            "On Demand \"${pl.name}\": ${"%,d".format(saved)} $what, ${categories.size} categories; " +
                "${"%,d".format(db.lastChanges.first)} new or changed, ${"%,d".format(db.lastChanges.second)} removed"
        )
        val firstProblem = stoppedEarly ?: return

        // 2. Some panels cut off huge lists part-way (an "EOFException" partway through).
        //    Ask again one category at a time: many small lists instead of one huge one.
        if (categories.isEmpty() || firstProblem.message == "HTTP 429") {
            reportStop(pl, what, saved, firstProblem)
            if (saved == 0) throw firstProblem
            return
        }
        Log.w(TAG, "$what list stopped after $saved; importing by category (${catalogProblem(firstProblem)})")
        n = 0
        _status.value = OnDemandStatus(true, "Importing $what from ${pl.name} by category…")
        var failedCategories = 0
        val total = db.replace(pl.id, kind, categories, onBatchCommitted = ::catalogBatchCommitted) { emit ->
            for ((catId, _) in categories) {
                var problem: Throwable? = null
                streamItems(
                    pl, kind, "$api&action=$listAction&category_id=${enc(catId)}",
                    onStop = { problem = it }
                ) { emit(stored(it)); progress() }
                if (problem != null) failedCategories++
                // Stop on rate limits instead of keeping the provider busy refusing requests.
                if (problem?.message == "HTTP 429") break
            }
            // Category lists can omit uncategorized titles, even when every request succeeds.
            // Merge recovery results; only a complete full-catalog response can prune titles.
            false
        }
        com.nuvio.tv.livetv.model.LiveTvLoadReport.add(
            "On Demand: category recovery received ${"%,d".format(total)} $what; $failedCategories categories incomplete; saved titles kept"
        )
        if (failedCategories > 0) {
            lastProblem = "${pl.name}: received ${"%,d".format(total)} $what by category, but $failedCategories categories " +
                "didn't finish. Saved titles were kept; it will try again in an hour."
        }
    }

    private fun reportStop(pl: PlaylistSource, what: String, saved: Int, e: Throwable) {
        lastProblem = "${pl.name} stopped sending $what after ${"%,d".format(saved)} " +
            "(${catalogProblem(e)}). Those were saved; it will try again in an hour."
    }

    /** Streams one response; parse/network failures keep completed batches and trigger recovery. */
    private fun streamItems(
        pl: PlaylistSource,
        kind: VodKind,
        url: String,
        onStop: (Throwable) -> Unit,
        onItem: (VodItem) -> Unit
    ) {
        com.nuvio.tv.livetv.data.BackgroundWork.importCheckpoint()
        var playbackCheckpoint = 0
        val request = Request.Builder().url(url)
            .header("User-Agent", pl.userAgent.ifBlank { LiveTvRepository.DEFAULT_UA }).build()
        val response = try {
            http.newCall(request).execute()
        } catch (e: java.io.IOException) {
            onStop(e); return
        }
        response.use { r ->
            if (!r.isSuccessful) { onStop(IllegalStateException("HTTP ${r.code}")); return }
            val body = r.body ?: run { onStop(IllegalStateException("Empty response")); return }
            try {
                readXtreamCatalog(
                    body.charStream(), if (kind == VodKind.MOVIE) "stream_id" else "series_id",
                    onInvalidEntry = { onStop(XtreamCatalogException()) }
                ) { f ->
                    if (playbackCheckpoint++ % 64 == 0) {
                        com.nuvio.tv.livetv.data.BackgroundWork.importCheckpoint()
                    }
                    val id = f.getValue(if (kind == VodKind.MOVIE) "stream_id" else "series_id")
                    val name = f["name"]?.trim().orEmpty().ifBlank { f["title"].orEmpty() }
                    // Treat unusable rows as incomplete, rather than pruning previously saved titles.
                    if (name.isBlank()) { onStop(XtreamCatalogException()); return@readXtreamCatalog }
                    onItem(
                        VodItem(
                            playlistId = pl.id, kind = kind, id = id, name = name,
                            icon = (if (kind == VodKind.MOVIE) f["stream_icon"] else f["cover"])?.takeIf { it.startsWith("http") },
                            categoryId = f["category_id"].orEmpty(),
                            ext = f["container_extension"]?.takeIf { it.isNotBlank() },
                            tmdbId = (f["tmdb"] ?: f["tmdb_id"])?.takeIf { it.isNotBlank() && it != "0" },
                            year = listOf(f["year"], f["releaseDate"], f["release_date"]).firstNotNullOfOrNull { yearOf(it) }
                                ?.takeIf { it <= OnDemandDatabase.latestYear() }
                                ?: OnDemandDatabase.releaseYearInName(name),
                            rating = f["rating"]?.takeIf { it.isNotBlank() && it != "0" },
                            addedSec = (f["added"] ?: f["last_modified"])?.toLongOrNull() ?: 0L,
                            genre = f["genre"]?.trim()?.takeIf { it.isNotBlank() }
                        )
                    )
                }
            } catch (e: XtreamCatalogException) {
                onStop(e)
            }
        }
    }

    /** Never include provider response text, request URLs or credentials in diagnostics. */
    private fun catalogProblem(e: Throwable): String = when {
        e is android.database.sqlite.SQLiteFullException -> "Storage is full. Free some storage and try again"
        e is XtreamCatalogException -> "The provider catalog was incomplete or invalid"
        e is java.net.SocketTimeoutException -> "The provider timed out"
        e.message?.matches(Regex("HTTP [0-9]{3}")) == true -> e.message!!
        e is java.io.IOException -> "The provider connection failed"
        else -> "Import failed (${e.javaClass.simpleName})"
    }

    // ------------------------------------------------------------------ reading

    suspend fun categories(kind: VodKind): List<VodCategory> = withContext(Dispatchers.IO) {
        runCatching { db.categories(kind) }.getOrDefault(emptyList())
    }

    suspend fun items(kind: VodKind, category: VodCategory?, hidden: Set<String>, newestFirst: Boolean, limit: Int, offset: Int, sort: VodSort = VodSort.DEFAULT, genre: String? = null, merge: Boolean = true, seed: Long = 0, prefetchArtwork: Boolean = true) =
        withContext(Dispatchers.IO) {
            runCatching { db.items(kind, category, hidden, newestFirst, limit, offset, sort, genre, merge, seed) }.getOrDefault(emptyList())
                .also { if (prefetchArtwork) queueArtwork(it) }
        }

    /** One version of a title you can pick: where it's from and what it is. */
    data class Version(val item: VodItem, val label: String, val detail: String)

    /** Every copy of [item] (other qualities, other categories, other providers). */
    suspend fun versions(item: VodItem): List<Version> = withContext(Dispatchers.IO) {
        val all = runCatching { db.versions(item) }.getOrDefault(listOf(item)).ifEmpty { listOf(item) }
        val playlists = prefs.playlists.first().associateBy { it.id }
        val catNames = HashMap<String, Map<String, String>>()
        val preferredLanguage = systemLanguage()
        all.map { v ->
            val cats = catNames.getOrPut(v.playlistId) { runCatching { db.categoryNames(v.playlistId, v.kind) }.getOrDefault(emptyMap()) }
            val quality = qualityOf(v.name)
            val label = listOfNotNull(quality, v.ext?.uppercase()).joinToString(" · ").ifBlank { "Standard" }
            val detail = listOfNotNull(
                playlists[v.playlistId]?.name.takeIf { playlists.size > 1 },
                cats[v.categoryId],
                v.year?.toString()
            ).joinToString(" · ")
            val category = cats[v.categoryId].orEmpty()
            Version(v, label, detail) to VodSourceRanking.key(
                VodLanguagePreference.resolve(null, null, v.name, category), preferredLanguage, null, v.name, category)
        }.sortedWith(compareBy(VodSourceRanking.comparator) { it.second }).map { it.first }
    }

    private fun qualityOf(name: String): String? {
        val n = name.lowercase()
        return when {
            Regex("""\b(4k|uhd|2160p)\b""").containsMatchIn(n) -> "4K"
            Regex("""\b(fhd|1080p)\b""").containsMatchIn(n) -> "Full HD"
            Regex("""\b(hd|720p)\b""").containsMatchIn(n) -> "HD"
            Regex("""\b(sd|480p)\b""").containsMatchIn(n) -> "SD"
            else -> null
        }?.let { q -> if (Regex("""\b(hevc|x265|h265)\b""").containsMatchIn(n)) "$q HEVC" else q }
    }

    /** Genres from your addons' metadata, saved for titles the provider sent none for. */
    suspend fun fillGenres(item: VodItem, genres: List<String>) = withContext(Dispatchers.IO) {
        val text = genres.map { it.trim() }.filter { it.isNotBlank() }.distinct().joinToString(", ")
        if (text.isNotBlank() && item.genre.isNullOrBlank()) runCatching { db.fillGenre(item, text) }
        Unit
    }

    suspend fun genres(kind: VodKind): List<Pair<String, Int>> = withContext(Dispatchers.IO) {
        runCatching { db.genres(kind) }.getOrDefault(emptyList())
    }

    suspend fun search(kind: VodKind, text: String, hidden: Set<String>, sort: VodSort = VodSort.DEFAULT, merge: Boolean = true) = withContext(Dispatchers.IO) {
        runCatching { db.search(kind, text, hidden, sort = sort, merge = merge) }.getOrDefault(emptyList()).also(::queueArtwork)
    }

    /** Searches the full imported library for one login, a page at a time. */
    suspend fun searchPlaylist(playlistId: String, kind: VodKind?, text: String, hidden: Set<String>,
        merge: Boolean, limit: Int, offset: Int): List<VodItem> = withContext(Dispatchers.IO) {
        db.search(kind, text, hidden, limit = limit, merge = merge, playlistId = playlistId, offset = offset).also(::queueArtwork)
    }

    private suspend fun playlist(id: String): PlaylistSource? = prefs.playlists.first().firstOrNull { it.id == id }

    /** A title by its uid ("movie:<playlist>:<id>"). */
    suspend fun itemByUid(uid: String): VodItem? = withContext(Dispatchers.IO) {
        val parts = uid.split(':', limit = 3)
        if (parts.size != 3) return@withContext null
        val kind = if (parts[0] == VodKind.SERIES.key) VodKind.SERIES else VodKind.MOVIE
        runCatching { db.item(parts[1], kind, parts[2]) }.getOrNull()
    }

    internal suspend fun resolvePortalMarker(marker: String): StalkerPortalClient.Link = withContext(Dispatchers.IO) {
        require(marker.startsWith(StalkerVod.PREFIX))
        val ref = ("http://" + marker.removePrefix(StalkerVod.PREFIX)).toHttpUrl()
        val item = requireNotNull(itemByUid(ref.pathSegments.single())) { "Portal title no longer available." }
        val source = requireNotNull(playlist(item.playlistId)?.takeIf { (it.isStalker || it.isM3u) && it.enabled && it.importVod })
        val series = item.kind == VodKind.SERIES
        check((if (series) source.vodSeries else source.vodMovies) &&
            source.vodCategories(series)?.contains(item.categoryId) != false) { "Portal category is excluded." }
        val user = prefs.userState.first()
        val category = listOf(item.kind.key, item.playlistId, item.categoryId).joinToString(":")
        val name = db.categoryName(item.playlistId, item.kind, item.categoryId).orEmpty()
        check(category !in user.vodHiddenCategories &&
            !com.nuvio.tv.livetv.parental.ParentalControls.isLocked("vod:$category", name, prefs.settings.first(), user.lockedGroups)) {
            "Portal category is unavailable."
        }
        val season = ref.queryParameter("s")?.toIntOrNull()
        val episode = ref.queryParameter("e")?.toIntOrNull()
        require((season != null) == series && (episode != null) == series)
        val entry = ref.queryParameter("entry")
        if (source.isM3u) {
            if (item.id.startsWith("m3u-")) return@withContext requireNotNull(db.m3u.resolve(source, item, season, episode, entry)) { "Playlist title unavailable." }
            val login = requireNotNull(db.m3u.login(source)) { "Playlist login unavailable." }
            val provider = login.forCatalog(source)
            val path = if (!series) "movie" else "series"
            val part = if (!series) item.id + "." + (item.ext ?: "mp4") else {
                val ep = info(item)?.episodes?.firstOrNull { it.season == season && it.episode == episode && (entry == null || it.id == entry) }
                requireNotNull(ep) { "Playlist episode unavailable." }
                ep.id + "." + ep.ext
            }
            val headers = if (source.userAgent.isBlank()) emptyMap() else mapOf("User-Agent" to source.userAgent)
            return@withContext StalkerPortalClient.Link("${provider.xtreamBase()}/$path/${enc(login.username)}/${enc(login.password)}/$part", headers)
        }
        stalker.resolve(source, item, season, episode, entry)
    }

    /** Movie link: /movie/user/pass/<id>.<ext> */
    suspend fun movieUrl(item: VodItem): String? {
        val pl = playlist(item.playlistId) ?: return null
        if (pl.isStalker || pl.isM3u) return StalkerVod.marker(item, m3u = pl.isM3u)
        return "${pl.xtreamBase()}/movie/${enc(pl.xtreamUsername)}/${enc(pl.xtreamPassword)}/${item.id}.${item.ext ?: "mp4"}"
    }

    /** Provider details for a movie or series (series include every episode). Cached. */
    suspend fun info(item: VodItem, forceRefresh: Boolean = false): VodInfo? = withContext(Dispatchers.IO) {
        val stored = playlist(item.playlistId) ?: return@withContext null
        if (stored.isM3u && item.id.startsWith("m3u-")) return@withContext if (db.m3u.current(stored)) db.m3u.info(item) else null
        val pl = if (stored.isM3u) db.m3u.login(stored)?.forCatalog(stored) ?: return@withContext null else stored
        val diskKey = "${item.uid}:${item.addedSec}:${stored.lastUpdatedMs}:${stored.isM3u}:" + java.security.MessageDigest.getInstance("SHA-256").digest(
            listOf(pl.xtreamServer, pl.xtreamUsername, pl.xtreamPassword, pl.userAgent, pl.stalkerPortal, pl.stalkerMac,
                pl.stalkerUsername, pl.stalkerPassword, pl.stalkerSerial, pl.stalkerDeviceId, pl.stalkerDeviceId2)
                .joinToString("\u0000").toByteArray()).toHexString()
        val cacheKey = "$diskKey:${_version.value}"
        val refreshable = !pl.isStalker && item.kind == VodKind.SERIES
        fun fresh(entry: CachedInfo) = !refreshable || SystemClock.elapsedRealtime() - entry.fetchedAt < SERIES_INFO_TTL_MS
        val before = infoCache[cacheKey]
        val refresh = refreshable && forceRefresh
        if (!refresh && before != null && fresh(before)) return@withContext before.info
        infoLocks.getOrPut(cacheKey) { Mutex() }.withLock {
            val cached = infoCache[cacheKey]
            if (cached != null && fresh(cached) && (!refresh || cached !== before)) return@withLock cached.info
            if (!pl.isStalker && !refresh) {
                infoDisk?.read(diskKey) { episode ->
                    episodeUrl(pl, item, stored.isM3u, episode.season, episode.episode, episode.id, episode.ext)
                }?.let { storedInfo ->
                    if (storedInfo.value.episodes.size <= 200) {
                        val age = (System.currentTimeMillis() - (storedInfo.expires - SERIES_INFO_TTL_MS)).coerceAtLeast(0)
                        infoCache[cacheKey] = CachedInfo(storedInfo.value, SystemClock.elapsedRealtime() - age)
                    }
                    return@withLock storedInfo.value
                }
            }
            val result = if (pl.isStalker) {
                try { stalker.info(pl, item) }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { null }
            } else fetchXtreamInfo(pl, item, stored.isM3u)
            if (result != null) {
                if (result.episodes.size <= 200) infoCache[cacheKey] = CachedInfo(result)
                else infoCache.remove(cacheKey)
                if (!pl.isStalker) infoDisk?.save(diskKey, result, pl, System.currentTimeMillis() + SERIES_INFO_TTL_MS)
            }
            result ?: cached?.info
        }
    }

    private fun episodeUrl(pl: PlaylistSource, item: VodItem, fromM3u: Boolean,
                           season: Int, num: Int, id: String, ext: String) =
        if (fromM3u) StalkerVod.marker(item, season, num, id, m3u = true) else "${pl.xtreamBase()}/series/${enc(pl.xtreamUsername)}/${enc(pl.xtreamPassword)}/$id.$ext"

    private fun fetchXtreamInfo(pl: PlaylistSource, item: VodItem, fromM3u: Boolean): VodInfo? {
        val api = pl.xtreamApiUrl()
        val action = if (item.kind == VodKind.MOVIE) "get_vod_info&vod_id=${item.id}" else "get_series_info&series_id=${item.id}"
        val json = runCatching { JSONObject(getText("$api&action=$action", pl.userAgent, detailHttp)) }.getOrNull() ?: return null
        val info = json.optJSONObject("info") ?: JSONObject()
        val episodes = ArrayList<VodEpisode>()
        json.optJSONObject("episodes")?.let { byseason ->
            byseason.keys().forEach { seasonKey ->
                val arr = byseason.optJSONArray(seasonKey) ?: return@forEach
                for (i in 0 until arr.length()) {
                    val e = arr.optJSONObject(i) ?: continue
                    val id = e.optString("id").ifBlank { continue }
                    val ext = e.optString("container_extension").ifBlank { "mp4" }
                    val season = e.optString("season").toIntOrNull() ?: seasonKey.toIntOrNull() ?: 1
                    val num = e.optString("episode_num").toIntOrNull() ?: (i + 1)
                    val einfo = e.optJSONObject("info")
                    episodes += VodEpisode(
                        season = season,
                        episode = num,
                        id = id,
                        ext = ext,
                        title = e.optString("title").ifBlank { "Episode $num" },
                        plot = einfo?.optString("plot")?.takeIf { it.isNotBlank() },
                        image = einfo?.optString("movie_image")?.takeIf { it.startsWith("http") },
                        url = episodeUrl(pl, item, fromM3u, season, num, id, ext),
                        tech = einfo?.let { parseTech(it) },
                        imdbId = (einfo?.optString("imdb_id") ?: e.optString("imdb_id")).takeIf(IMDB_ID::matches),
                        tmdbId = (einfo?.optString("tmdb_id") ?: e.optString("tmdb_id")).toLongOrNull()?.takeIf { it > 0 },
                        tvdbId = (einfo?.optString("tvdb_id") ?: e.optString("tvdb_id")).toLongOrNull()?.takeIf { it > 0 },
                        airDate = sequenceOf(einfo, e).filterNotNull().firstNotNullOfOrNull { fields ->
                            sequenceOf("air_date", "airDate", "release_date", "releasedate", "releaseDate")
                                .firstNotNullOfOrNull { parseEpisodeReleaseLocalDate(fields.optString(it), ZoneOffset.UTC) }
                        }
                    )
                }
            }
        }
        return VodInfo(
            plot = info.optString("plot").ifBlank { info.optString("description") }.takeIf { it.isNotBlank() },
            cover = (info.optString("movie_image").ifBlank { info.optString("cover") }).takeIf { it.startsWith("http") },
            backdrop = info.optJSONArray("backdrop_path")?.optString(0)?.takeIf { it.startsWith("http") },
            genre = info.optString("genre").takeIf { it.isNotBlank() },
            releaseDate = (info.optString("releasedate").ifBlank { info.optString("releaseDate") }).takeIf { it.isNotBlank() },
            durationText = info.optString("duration").takeIf { it.isNotBlank() },
            episodes = episodes.sortedWith(compareBy({ it.season }, { it.episode })),
            tech = parseTech(info),
            tmdbId = info.optString("tmdb_id").ifBlank { info.optString("tmdb") }.takeIf { it.toLongOrNull()?.let { id -> id > 0 } == true },
            imdbId = info.optString("imdb_id").takeIf(IMDB_ID::matches)
        )
    }

    // ------------------------------------------------------------------ poster cache

    suspend fun cachedPoster(item: VodItem): Pair<String, Long>? = withContext(Dispatchers.IO) {
        runCatching { db.cachedPoster(item.uid) }.getOrNull()
    }

    /** Source-only catalogues keep every candidate. Artwork addresses are a bounded browsing cache. */
    private fun queueArtwork(items: List<VodItem>) {
        if (items.isEmpty()) return
        scope.launch(com.nuvio.tv.livetv.data.BackgroundWork.quiet) {
            val sources = prefs.playlists.first().associateBy { it.id }
            items.filter { it.icon == null && it.artworkCheckedAt < System.currentTimeMillis() - 24 * 60 * 60_000L }
                .groupBy { Triple(it.playlistId, it.kind, it.categoryId) }.forEach { (group, page) ->
                    val source = sources[group.first]?.takeIf { it.enabled && it.importVod && it.vodSourceOnly } ?: return@forEach
                    if (!artworkInFlight.add(group)) return@forEach
                    try {
                    val requestKey = group.toString() + page.map { it.id }.sorted().joinToString("\u0000")
                    val now = System.currentTimeMillis()
                    val previous = artworkAttempts[requestKey]
                    if (previous != null && now - previous < 5 * 60_000L) return@forEach
                    artworkAttempts[requestKey] = now
                    if (artworkAttempts.size > 500) artworkAttempts.keys.take(100).forEach { artworkAttempts.remove(it) }
                    artworkGate.withPermit {
                        val wanted = page.mapTo(HashSet()) { it.id }
                        val urls = page.associate { it.id to null as String? }.toMutableMap()
                        var nearby = 0
                        var reachedPage = false
                        val action = if (group.second == VodKind.MOVIE) "get_vod_streams" else "get_series"
                        var stopped = false
                        if (source.isStalker) {
                            for (item in page) urls[item.id] = stalker.browseArtwork(source, item)
                        } else if (source.isM3u && page.all { it.id.startsWith("m3u-") }) {
                            page.forEach { item -> urls[item.id] = db.m3u.artwork(item) }
                        } else {
                            val provider = if (source.isM3u) db.m3u.login(source)?.forCatalog(source) ?: return@forEach else source
                            streamItems(provider, group.second, "${provider.xtreamApiUrl()}&action=$action&category_id=${enc(group.third)}",
                            onStop = { stopped = true }) {
                            if (it.id in wanted) { urls[it.id] = it.icon; reachedPage = true }
                            else if (reachedPage && nearby++ < 40) urls[it.id] = it.icon
                            }
                        }
                        val current = prefs.playlists.first().firstOrNull { it.id == source.id }
                        if (!stopped && current?.vodSourceOnly == true && current.enabled && current.importVod &&
                            current.vodImportPolicy() == source.vodImportPolicy() && current.xtreamServer == source.xtreamServer &&
                            current.xtreamUsername == source.xtreamUsername && current.xtreamPassword == source.xtreamPassword &&
                            current.stalkerPortal == source.stalkerPortal && current.stalkerMac == source.stalkerMac &&
                            current.stalkerUsername == source.stalkerUsername && current.stalkerPassword == source.stalkerPassword &&
                            current.stalkerSerial == source.stalkerSerial) {
                            db.cacheBrowseArtwork(source.id, group.second, urls)
                            _artworkUpdates.emit(urls.mapKeys { "${group.second.key}:${source.id}:${it.key}" })
                        }
                    }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        // Artwork is disposable. A full disk or provider error must not break playback.
                        Log.w(TAG, "Could not cache catalogue artwork: ${error.javaClass.simpleName}")
                    } finally { artworkInFlight.remove(group) }
                }
        }
    }

    suspend fun cachePoster(item: VodItem, poster: String?, title: String? = null) = withContext(Dispatchers.IO) {
        runCatching { db.cachePoster(item.uid, poster, title) }
        Unit
    }

    suspend fun cachedTitle(item: VodItem): String? = withContext(Dispatchers.IO) {
        runCatching { db.cachedTitle(item.uid) }.getOrNull()
    }

    /** The name (and year) typed for this title with "Fix poster", if any. */
    suspend fun posterFix(item: VodItem): Pair<String, Int?>? = withContext(Dispatchers.IO) {
        runCatching { db.posterFix(item.uid) }.getOrNull()
    }

    /** "Fix poster": the name (and year) to look this title up by; a blank name goes back to automatic. */
    suspend fun setPosterFix(item: VodItem, title: String, year: Int?) = withContext(Dispatchers.IO) {
        runCatching { db.setPosterFix(item.uid, title, year) }
        Unit
    }

    // ------------------------------------------------------------------ "Watch On Demand"

    /** A playable On Demand copy of something you opened in Nuvio. */
    data class OnDemandSource(
        val label: String,
        val url: String,
        val headers: Map<String, String>,
        val title: String = "",
        val year: Int? = null,
        val providerName: String = "",
        val ext: String? = null,
        val tech: VodTech? = null,
        val episodeTag: String? = null,
        val playlistId: String = "",
        val languages: Set<String> = emptySet(),
        val categoryName: String = "",
        val episodeTitle: String = "",
        val catalogEntry: String = ""
    )

    /** Indexed title lookup; no catalogue import or broad scan is required to open an episode. */
    internal suspend fun integratedSources(target: VodStreamTarget, playlistId: String, forceRefresh: Boolean = false): List<OnDemandSource> = withContext(Dispatchers.IO) {
        val pl = playlist(playlistId)?.takeIf { it.enabled && it.supportsVod && it.importVod } ?: return@withContext emptyList()
        prefixMutex.withLock {
            if (!prefixesReady) { db.loadPrefixes(); prefixesReady = true }
        }
        val candidates = linkedMapOf<String, VodItem>()
        target.tmdbId?.let { db.byTmdb(target.kind, it).forEach { item -> candidates[item.uid] = item } }
        (target.alternateTitles + target.title).filter { it.isNotBlank() }.forEach { title ->
            db.byTitle(target.kind, title).forEach { candidates.putIfAbsent(it.uid, it) }
        }
        val user = prefs.userState.first()
        val settings = prefs.settings.first()
        val headers = if (pl.userAgent.isBlank()) emptyMap() else mapOf("User-Agent" to pl.userAgent)
        val preferredLanguage = systemLanguage()
        val allowed = candidates.values.filter { item ->
            item.playlistId == playlistId && "${item.kind.key}:${item.playlistId}:${item.categoryId}" !in user.vodHiddenCategories &&
                !com.nuvio.tv.livetv.parental.ParentalControls.isLocked("vod:${item.kind.key}:${item.playlistId}:${item.categoryId}",
                    db.categoryName(item.playlistId, item.kind, item.categoryId).orEmpty(), settings, user.lockedGroups)
        }
        Log.d("IptvVod", "Catalogue lookup: candidates=${candidates.size} allowed=${allowed.size}")
        kotlinx.coroutines.coroutineScope {
            allowed.map { item -> async {
                detailRequests.withPermit {
                    // A catalog's matching TMDB id is sufficient for a movie link. Other cases
                    // verify the detail response before trusting a title/year fallback.
                    val detail = if (target.kind == VodKind.SERIES || !VodMatchPolicy.titleMatches(target, item)) info(item, forceRefresh) else null
                    if (!VodMatchPolicy.parentMatches(target, item, detail)) return@withPermit emptyList()
                    val episodes = if (target.kind == VodKind.SERIES) VodMatchPolicy.episodes(target, detail?.episodes.orEmpty(), item.name) else emptyList()
                    val category = db.categoryName(item.playlistId, item.kind, item.categoryId).orEmpty()
                    Log.d("IptvVod", "Catalogue detail: episodes=${detail?.episodes?.size ?: 0} matched=${episodes.size}")
                    if (target.kind == VodKind.SERIES) episodes.map { episode ->
                        OnDemandSource("${pl.name} · S${episode.season}E${episode.episode} · ${episode.ext.uppercase()}", episode.url, headers,
                            item.name, item.year, pl.name, episode.ext, episode.tech,
                            "S%02dE%02d".format(episode.season, episode.episode), pl.id,
                            VodLanguagePreference.resolve(episode.tech?.languageCode ?: episode.tech?.language, episode.title, item.name, category), category, episode.title, "series:${item.id}:${episode.id}")
                    } else movieUrl(item)?.let { url -> listOf(OnDemandSource(
                        "${pl.name} · ${(item.ext ?: "mp4").uppercase()}", url, headers,
                        item.name, item.year, pl.name, item.ext ?: "mp4", detail?.tech, playlistId = pl.id,
                        languages = VodLanguagePreference.resolve(detail?.tech?.languageCode ?: detail?.tech?.language, null, item.name, category), categoryName = category, catalogEntry = "movie:${item.id}")) }.orEmpty()
                }
            } }.let { kotlinx.coroutines.awaitAll(*it.toTypedArray()).flatten() }
                .let { VodSourceRanking.sort(it, preferredLanguage) }
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun getText(url: String, userAgent: String, client: OkHttpClient = http): String {
        val request = Request.Builder().url(url).header("User-Agent", userAgent.ifBlank { LiveTvRepository.DEFAULT_UA }).build()
        client.newCall(request).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            return r.body?.string() ?: error("Empty response")
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s.trim(), "UTF-8")

    /** Reads the provider's media scan ("video" / "audio" / "bitrate" / "duration_secs"). */
    private fun parseTech(info: JSONObject): VodTech? {
        val v = info.optJSONObject("video")
        val a = info.optJSONObject("audio")
        val bitrate = info.optString("bitrate").toIntOrNull()?.takeIf { it > 0 }
        val duration = info.optString("duration_secs").toIntOrNull()?.takeIf { it > 0 }
            ?: info.optString("duration").split(':').takeIf { it.size == 3 }?.let { p ->
                (p[0].toIntOrNull() ?: 0) * 3600 + (p[1].toIntOrNull() ?: 0) * 60 + (p[2].toIntOrNull() ?: 0)
            }?.takeIf { it > 0 }
        if (v == null && a == null && bitrate == null && duration == null) return null
        val fps = v?.optString("r_frame_rate")?.let { r ->
            val parts = r.split('/')
            val n = parts.getOrNull(0)?.toDoubleOrNull()
            val d = parts.getOrNull(1)?.toDoubleOrNull() ?: 1.0
            if (n != null && d > 0) n / d else null
        }?.takeIf { it in 1.0..240.0 }
        val transfer = v?.optString("color_transfer").orEmpty()
        val hdr = when {
            v?.optJSONArray("side_data_list")?.toString()?.contains("DOVI", ignoreCase = true) == true -> "Dolby Vision"
            transfer.contains("smpte2084") -> "HDR10"
            transfer.contains("arib-std-b67") -> "HLG"
            else -> null
        }
        val lang = a?.optJSONObject("tags")?.optString("language")?.takeIf { it.isNotBlank() && it != "und" }?.let { code ->
            runCatching { java.util.Locale(code).displayLanguage }.getOrNull()?.takeIf { it.isNotBlank() && it != code } ?: code.uppercase()
        }
        return VodTech(
            width = v?.optInt("width")?.takeIf { it > 0 },
            height = v?.optInt("height")?.takeIf { it > 0 },
            videoCodec = v?.optString("codec_name")?.takeIf { it.isNotBlank() },
            fps = fps,
            hdr = hdr,
            audioCodec = a?.optString("codec_name")?.takeIf { it.isNotBlank() },
            channels = a?.optInt("channels")?.takeIf { it > 0 }
                ?: a?.optString("channel_layout")?.let(VodSourceRanking::layoutChannels),
            language = lang,
            bitrateKbps = bitrate,
            durationSecs = duration,
            languageCode = a?.optJSONObject("tags")?.optString("language")?.takeIf { it.isNotBlank() && it != "und" }
        )
    }

    private fun yearOf(s: String?): Int? =
        s?.let { Regex("""(19|20)\d{2}""").find(it)?.value?.toIntOrNull() }

    companion object {
        internal fun systemLanguage(): java.util.Locale = runCatching {
            android.content.res.Resources.getSystem().configuration.locales.get(0)
        }.getOrNull() ?: java.util.Locale.getDefault()
        private const val TAG = "OnDemand"
        private val IMDB_ID = Regex("tt[0-9]+")
        private const val SERIES_INFO_TTL_MS = 5 * 60 * 1000L
        /** Re-import each provider once a day. */
        private const val REFRESH_MS = 24L * 60 * 60 * 1000
    }
}

/** How long On Demand waits after the app starts before its heavier checks. */
private const val START_DELAY_MS = 20_000L
