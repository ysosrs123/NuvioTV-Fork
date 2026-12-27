package com.nuvio.tv.data.trailer

import android.util.Log
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.remote.api.TmdbVideoResult
import com.nuvio.tv.data.remote.api.TrailerApi
import com.nuvio.tv.data.local.TrailerSettingsDataStore
import com.nuvio.tv.data.local.TrailerSource
import java.time.Clock
import java.net.URI
import java.time.Instant
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private const val TAG = "TrailerService"
private const val TMDB_TRAILER_FALLBACK_LANGUAGE = "en-US"
private const val TMDB_TRAILER_MAX_CANDIDATES = 3
private const val YOUTUBE_REFUSAL_REST_MS = 10 * 60_000L
private const val LOW_RESOLUTION_TTL_MS = 5 * 60_000L

@Singleton
class TrailerService(
    private val trailerApi: TrailerApi,
    private val tmdbApi: TmdbApi,
    private val inAppYouTubeExtractor: InAppYouTubeExtractor,
    private val tmdbSettingsDataStore: TmdbSettingsDataStore,
    private val tmdbService: TmdbService,
    private val imdbTrailerResolver: ImdbTrailerResolver,
    private val trailerSettingsDataStore: TrailerSettingsDataStore,
    private val clock: Clock,
    private val mediaCache: TrailerMediaCache? = null,
    private val backendConfigured: Boolean = BuildConfig.TRAILER_API_URL.isNotBlank()
) {
    @Inject
    constructor(
        trailerApi: TrailerApi,
        tmdbApi: TmdbApi,
        inAppYouTubeExtractor: InAppYouTubeExtractor,
        tmdbSettingsDataStore: TmdbSettingsDataStore,
        tmdbService: TmdbService,
        imdbTrailerResolver: ImdbTrailerResolver,
        trailerSettingsDataStore: TrailerSettingsDataStore,
        mediaCache: TrailerMediaCache? = null
    ) : this(
        trailerApi = trailerApi,
        tmdbApi = tmdbApi,
        inAppYouTubeExtractor = inAppYouTubeExtractor,
        tmdbSettingsDataStore = tmdbSettingsDataStore,
        tmdbService = tmdbService,
        imdbTrailerResolver = imdbTrailerResolver,
        trailerSettingsDataStore = trailerSettingsDataStore,
        clock = Clock.systemUTC(),
        mediaCache = mediaCache
    )

    private val cache = TrailerSourceCache(clock)
    @Volatile private var youTubeRefusedUntilMs = 0L
    private val lookupLocks = Array(32) { Mutex() }
    // youtubeVideoId -> resolved playback source (success-only)
    private val youtubeSourceCache = ConcurrentHashMap<String, CachedTrailerPlaybackSource>()
    // Extractions running right now, by the same key as youtubeSourceCache
    private val inFlightYoutubeSources = ConcurrentHashMap<String, CompletableDeferred<TrailerPlaybackSource?>>()

    /**
     * True while YouTube is refusing requests. A missing trailer then says nothing about the
     * title, so callers should not remember it as "no trailer".
     */
    fun isRateLimited(): Boolean = inAppYouTubeExtractor.isRateLimited()

    /**
     * True for ten minutes after YouTube asked this device to sign in or run a bot check, or refused
     * the videos of several titles in a row; it is not asked meanwhile.
     */
    fun isYouTubeResting(): Boolean =
        clock.millis() < youTubeRefusedUntilMs || inAppYouTubeExtractor.isBotChecked() ||
            TrailerPlaybackFailures.isRefusingEveryTitle(clock.millis(), YOUTUBE_REFUSAL_REST_MS)

    /**
     * Search for a trailer by title, year, tmdbId, and type.
     * Returns the trailer playback source (video URL + optional separate audio URL) or null.
     */
    suspend fun getTrailerPlaybackSource(
        title: String,
        year: String? = null,
        tmdbId: String? = null,
        type: String? = null,
        ignoreUseTrailersGate: Boolean = false
    ): TrailerPlaybackSource? = lookupTrailer(title, year, tmdbId, type, ignoreUseTrailersGate).source

    /**
     * Same lookup as [getTrailerPlaybackSource], and also says whether a miss is definite
     * (nothing to try) or may have been a timeout, rate limit or failed request.
     */
    suspend fun lookupTrailer(
        title: String,
        year: String? = null,
        tmdbId: String? = null,
        type: String? = null,
        ignoreUseTrailersGate: Boolean = false
    ): TrailerLookupResult = withContext(Dispatchers.IO) {
        val settings = try { tmdbSettingsDataStore.settings.first() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
        val provider = try { trailerSettingsDataStore.settings.first().source }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { TrailerSource.YOUTUBE }
        val useYouTube = settings?.useTrailers == true || ignoreUseTrailersGate
        if (!useYouTube && provider != TrailerSource.IMDB) return@withContext TrailerLookupResult.DEFINITE_MISS

        val rawId = tmdbId?.removePrefix("tmdb:")?.removePrefix("movie:")?.removePrefix("series:")
            ?.substringBefore(':')?.substringBefore('/')?.trim()
        val suppliedImdb = rawId?.takeIf { Regex("tt\\d+").matches(it) }
        val numericId = rawId?.toIntOrNull()?.toString()
        val language = normalizeTmdbTrailerLanguage(settings?.language)
        val mediaType = normalizeTmdbMediaType(type)
        val identity = suppliedImdb ?: numericId ?: "$title|$year"
        val key = "$identity|$mediaType|$provider|$language|$useYouTube"
        lookupLocks[(key.hashCode() and Int.MAX_VALUE) % lookupLocks.size].withLock {
            cache.get(key)?.let { entry ->
                val source = entry.source
                if (source == null) return@withLock TrailerLookupResult.DEFINITE_MISS
                if (!TrailerPlaybackFailures.hasFailed(source.videoUrl)) return@withLock TrailerLookupResult(source)
                cache.invalidate(source.videoUrl)
                imdbTrailerResolver.invalidate(source.videoUrl)
            }
            try {
                var imdbFailed = false
                var imdbId: String? = null
                // No HD trailer anywhere: IMDb's SD one beats an empty trailer slot.
                suspend fun lowResolution(): TrailerLookupResult? {
                    return imdbId?.let { imdbLowResolution(key, it) }?.let { TrailerLookupResult(it) }
                }
                if (provider == TrailerSource.IMDB) {
                    val imdb = suppliedImdb ?: numericId?.toInt()?.let {
                        tmdbService.tmdbToImdb(it, mediaType ?: "movie")
                    }
                    imdbId = imdb
                    if (imdb != null) {
                        val source = imdbTrailerResolver.resolve(imdb, type)
                        if (source != null && TrailerSourceExpiry.isUsable(source, clock.millis())) {
                            mediaCache?.initialize()
                            val fresh = source.copy(validUntilMs = minOf(clock.millis() + 30 * 60_000L, TrailerSourceExpiry.expiresAtMs(source)))
                            cache.put(key, fresh)
                            return@withLock TrailerLookupResult(fresh)
                        }
                        imdbFailed = true
                    }
                }
                if (!useYouTube) return@withLock lowResolution() ?: TrailerLookupResult(null, definiteMiss = !imdbFailed)
                val resolvedTmdb = numericId ?: suppliedImdb?.let { tmdbService.ensureTmdbId(it, type ?: "movie") }
                // While YouTube turns this device away, IMDb stands in and YouTube is left alone.
                val youTubeFirst = provider != TrailerSource.IMDB
                val youTubeResting = youTubeFirst && isYouTubeResting()
                suspend fun askYouTube(): TrailerLookupResult =
                    lookupTmdbTrailer(resolvedTmdb, type, title, year, language).also {
                        if (youTubeFirst) {
                            if (it.signInDemanded) youTubeRefusedUntilMs = clock.millis() + YOUTUBE_REFUSAL_REST_MS
                            else if (it.source != null) youTubeRefusedUntilMs = 0L
                        }
                    }
                // YouTube handed out a link for this title and refused the video: IMDb goes first for it.
                val titleId = "$mediaType:${resolvedTmdb ?: identity}"
                val videoRefused = youTubeFirst && !youTubeResting && TrailerPlaybackFailures.isTitleRefused(titleId)
                var lookup = if (youTubeResting || videoRefused) TrailerLookupResult(null, youTubeBlocked = true)
                else askYouTube()
                // No YouTube trailer played for this title: IMDb's trailer beats an empty slot.
                if (youTubeFirst && lookup.source == null && (lookup.youTubeBlocked || !lookup.definiteMiss)) {
                    val standIn = try {
                        val imdb = suppliedImdb ?: numericId?.toInt()?.let {
                            tmdbService.tmdbToImdb(it, mediaType ?: "movie")
                        }
                        if (lookup.youTubeBlocked) imdbId = imdb
                        if (imdb == null) Log.d(TAG, "IMDb stand-in skipped: no IMDb id")
                        imdb?.let { imdbStandIn(key, it) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Log.d(TAG, "IMDb stand-in error: ${error.message}")
                        null
                    }
                    if (standIn != null) {
                        TrailerTries.note("IMDb stood in for YouTube")
                        return@withLock TrailerLookupResult(standIn)
                    }
                }
                if (lookup.source == null) lowResolution()?.let { return@withLock it }
                if (videoRefused) lookup = askYouTube()
                lookup.source?.let { TrailerPlaybackFailures.noteYouTubeLink(it.videoUrl, titleId) }
                val ttl = if (provider == TrailerSource.IMDB) 30_000L else 30 * 60_000L
                val source = lookup.source?.let {
                    it.copy(validUntilMs = minOf(clock.millis() + ttl, TrailerSourceExpiry.expiresAtMs(it)))
                }
                if (source == null) TrailerTries.note(TrailerTries.missed(lookup))
                val definiteMiss = lookup.definiteMiss && !imdbFailed
                val refused = lookup.refused && !imdbFailed
                // Retry the preferred provider soon after a YouTube fallback.
                if (source != null) cache.put(key, source, ttl)
                else if (resolvedTmdb != null && definiteMiss) cache.put(key, null, 30_000L)
                // YouTube refused every video and IMDb had nothing: don't run the same extractions on every visit.
                else if (refused && !lookup.youTubeBlocked) cache.put(key, null, YOUTUBE_REFUSAL_REST_MS)
                TrailerLookupResult(source, definiteMiss, refused)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e(TAG, "Trailer lookup failed", error)
                TrailerLookupResult(null, definiteMiss = false)
            }
        }
    }

    /**
     * IMDb's trailer for a title whose own YouTube ids can't be asked right now. It needs nothing but
     * the IMDb id, so TMDB is never called.
     */
    suspend fun lookupImdbStandIn(imdbId: String): TrailerPlaybackSource? = withContext(Dispatchers.IO) {
        val key = "$imdbId|stand-in"
        lookupLocks[(key.hashCode() and Int.MAX_VALUE) % lookupLocks.size].withLock {
            cache.get(key)?.source?.let { cached ->
                if (!TrailerPlaybackFailures.hasFailed(cached.videoUrl)) return@withLock cached
                cache.invalidate(cached.videoUrl)
                imdbTrailerResolver.invalidate(cached.videoUrl)
            }
            try {
                imdbStandIn(key, imdbId) ?: imdbLowResolution(key, imdbId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.d(TAG, "IMDb stand-in error: ${error.message}")
                null
            }
        }
    }

    private suspend fun imdbStandIn(key: String, imdbId: String): TrailerPlaybackSource? =
        imdbTrailerResolver.resolveFromDataService(imdbId)
            ?.takeIf { TrailerSourceExpiry.isUsable(it, clock.millis()) }
            ?.let { remember(key, it, YOUTUBE_REFUSAL_REST_MS) }

    private suspend fun imdbLowResolution(key: String, imdbId: String): TrailerPlaybackSource? {
        val sd = imdbTrailerResolver.lowResolutionFallback(imdbId)
        Log.d(TAG, "IMDb SD trailer for $imdbId: ${if (sd != null) "used" else "none"}")
        return sd?.let { remember(key, it, LOW_RESOLUTION_TTL_MS) }
    }

    private suspend fun remember(key: String, source: TrailerPlaybackSource, ttlMs: Long): TrailerPlaybackSource {
        mediaCache?.initialize()
        val fresh = source.copy(validUntilMs = minOf(clock.millis() + ttlMs, TrailerSourceExpiry.expiresAtMs(source)))
        cache.put(key, fresh, ttlMs)
        return fresh
    }

    suspend fun preload(source: TrailerPlaybackSource) { mediaCache?.preload(source) }

    /**
     * Search for a trailer and return its primary video URL for existing call sites.
     */
    suspend fun getTrailerUrl(
        title: String,
        year: String? = null,
        tmdbId: String? = null,
        type: String? = null
    ): String? {
        return getTrailerPlaybackSource(
            title = title,
            year = year,
            tmdbId = tmdbId,
            type = type
        )?.videoUrl
    }

    suspend fun getExternalTrailerUrl(
        tmdbId: String?,
        type: String?
    ): String? = withContext(Dispatchers.IO) {
        // Parse the id first so an invalid/null tmdbId short-circuits without
        // touching the settings DataStore at all.
        val numericTmdbId = tmdbId?.toIntOrNull() ?: return@withContext null
        // Read settings once and use for both the "Disable Trailers" gate and
        // the trailer language. See #1647 for the gate rationale.
        val tmdbSettings = runCatching { tmdbSettingsDataStore.settings.first() }.getOrNull()
        if (tmdbSettings?.useTrailers != true) {
            return@withContext null
        }
        val mediaType = normalizeTmdbMediaType(type)
        val tmdbLanguage = normalizeTmdbTrailerLanguage(tmdbSettings.language)
        val tmdbResults = fetchTmdbVideos(numericTmdbId, mediaType, tmdbLanguage).orEmpty()
        rankTmdbVideoCandidates(tmdbResults, preferredLanguageCode = tmdbLanguage)
            .firstOrNull()
            ?.key
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.let { "https://www.youtube.com/watch?v=$it" }
    }

    /**
     * TMDB-first resolution using /movie/{id}/videos or /tv/{id}/videos.
     */
    suspend fun getTrailerPlaybackSourceFromTmdbId(
        tmdbId: String?,
        type: String?,
        title: String? = null,
        year: String? = null,
        languageOverride: String? = null
    ): TrailerPlaybackSource? = lookupTmdbTrailer(tmdbId, type, title, year, languageOverride).source

    private suspend fun lookupTmdbTrailer(
        tmdbId: String?,
        type: String?,
        title: String?,
        year: String?,
        languageOverride: String?
    ): TrailerLookupResult = withContext(Dispatchers.IO) {
        val numericTmdbId = tmdbId?.toIntOrNull()
            ?: return@withContext TrailerLookupResult(null, definiteMiss = false)
        val mediaType = normalizeTmdbMediaType(type)
        val tmdbLanguage = languageOverride ?: getPreferredTmdbTrailerLanguage()
        Log.d(
            TAG,
            "TMDB trailer lookup start: tmdbId=$numericTmdbId type=${mediaType ?: "unknown"} language=$tmdbLanguage"
        )

        val tmdbResults = fetchTmdbVideos(numericTmdbId, mediaType, tmdbLanguage)
            ?: return@withContext TrailerLookupResult(null, definiteMiss = false)

        val candidates = rankTmdbVideoCandidates(tmdbResults, preferredLanguageCode = tmdbLanguage)
        Log.d(TAG, "TMDB candidate count: ${candidates.size}")

        var tried = 0
        var refused = 0
        var blocked = false
        var signIn = false
        val triedKeys = mutableSetOf<String>()

        suspend fun tryCandidates(list: List<TmdbVideoResult>): TrailerPlaybackSource? {
            for (candidate in list.take(TMDB_TRAILER_MAX_CANDIDATES)) {
                if (inAppYouTubeExtractor.isRateLimited()) {
                    Log.w(TAG, "YouTube is rate limiting, not trying the remaining TMDB candidates")
                    blocked = true
                    if (inAppYouTubeExtractor.isBotChecked()) signIn = true
                    return null
                }
                val key = candidate.key?.trim().orEmpty()
                if (key.isBlank() || !triedKeys.add(key)) continue
                Log.d(
                    TAG,
                    "TMDB selected candidate: type=${candidate.type.orEmpty()} " +
                        "official=${candidate.official == true} lang=${candidate.iso6391.orEmpty()} " +
                        "key=${obfuscateYoutubeKey(key)}"
                )

                val youtubeUrl = "https://www.youtube.com/watch?v=$key"
                getTrailerPlaybackSourceFromYouTubeUrl(
                    youtubeUrl = youtubeUrl,
                    title = title,
                    year = year
                )?.let { return it }
                tried++
                val reason = inAppYouTubeExtractor.unplayableReason(youtubeUrl)
                if (reason != null) refused++

                Log.d(
                    TAG,
                    "TMDB candidate extraction failed, trying next: key=${obfuscateYoutubeKey(key)} reason=$reason"
                )
                if (reason == YouTubeUnplayableReason.SIGN_IN_REQUIRED || inAppYouTubeExtractor.isRateLimited()) {
                    blocked = true
                    signIn = reason == YouTubeUnplayableReason.SIGN_IN_REQUIRED || inAppYouTubeExtractor.isBotChecked()
                    return null
                }
            }
            return null
        }

        tryCandidates(candidates)?.let { return@withContext TrailerLookupResult(it) }

        var englishCandidates = emptyList<TmdbVideoResult>()
        val englishAlreadyAsked = tmdbLanguage.substringBefore('-').equals("en", ignoreCase = true) ||
            tmdbResults.all { it.iso6391.equals("en", ignoreCase = true) }
        if (!blocked && !englishAlreadyAsked) {
            englishCandidates = fetchTmdbVideos(numericTmdbId, mediaType, TMDB_TRAILER_FALLBACK_LANGUAGE)
                ?.let { rankTmdbVideoCandidates(it, preferredLanguageCode = TMDB_TRAILER_FALLBACK_LANGUAGE) }
                ?.filter { it.key?.trim().orEmpty() !in triedKeys }
                .orEmpty()
            if (englishCandidates.isNotEmpty()) {
                Log.d(TAG, "No $tmdbLanguage trailer played, trying ${englishCandidates.size} English candidates")
            }
            tryCandidates(englishCandidates)?.let { return@withContext TrailerLookupResult(it) }
        }

        TrailerLookupResult(
            null,
            definiteMiss = candidates.isEmpty() && englishCandidates.isEmpty(),
            refused = tried > 0 && refused == tried && !inAppYouTubeExtractor.isRateLimited(),
            youTubeBlocked = blocked,
            signInDemanded = signIn
        )
    }

    /**
     * Resolve a YouTube trailer URL to a playback source (prefers in-app extraction).
     */
    suspend fun getTrailerPlaybackSourceFromYouTubeUrl(
        youtubeUrl: String,
        title: String? = null,
        year: String? = null
    ): TrailerPlaybackSource? = withContext(Dispatchers.IO) {
        try {
            val youtubeKey = youTubeVideoIdOf(youtubeUrl)?.takeIf { it.isNotBlank() }
                ?: return@withContext resolveYouTubeSource(youtubeUrl, null, title, year)
            freshEntry(youtubeSourceCache, youtubeKey)?.let { cached ->
                Log.d(TAG, "YouTube cache hit for key=${obfuscateYoutubeKey(youtubeKey)}")
                return@withContext cached
            }
            resolveYouTubeSourceOnce(youtubeKey) {
                // Re-check: another caller may have just finished this video.
                freshEntry(youtubeSourceCache, youtubeKey)
                    ?: resolveYouTubeSource(youtubeUrl, youtubeKey, title, year)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error getting trailer from YouTube: ${e.message}", e)
            null
        }
    }

    /**
     * The home hero, the focused card and the detail screen can all ask for the same video at
     * once. Only one of them runs [resolve]; the others wait for its result. The work stays in
     * the first caller's coroutine, so cancelling it still stops the requests; a waiting caller
     * then takes the work over.
     */
    private suspend fun resolveYouTubeSourceOnce(
        youtubeKey: String,
        resolve: suspend () -> TrailerPlaybackSource?
    ): TrailerPlaybackSource? {
        while (true) {
            val pending = CompletableDeferred<TrailerPlaybackSource?>()
            val inFlight = inFlightYoutubeSources.putIfAbsent(youtubeKey, pending)
            if (inFlight == null) {
                try {
                    return resolve().also { pending.complete(it) }
                } catch (e: Throwable) {
                    pending.completeExceptionally(e)
                    throw e
                } finally {
                    inFlightYoutubeSources.remove(youtubeKey, pending)
                }
            }
            try {
                return inFlight.await()
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Rethrows if this caller was cancelled; otherwise the one doing the work was.
                currentCoroutineContext().ensureActive()
            }
        }
    }

    private suspend fun resolveYouTubeSource(
        youtubeUrl: String,
        youtubeKey: String?,
        title: String?,
        year: String?
    ): TrailerPlaybackSource? {
        Log.d(TAG, "Attempting in-app YouTube extraction for ${summarizeUrl(youtubeUrl)}")
        val localSource = inAppYouTubeExtractor.extractPlaybackSource(youtubeUrl)
        if (localSource != null) {
            if (youtubeKey != null) {
                youtubeSourceCache[youtubeKey] = cachedEntry(localSource)
            }
            Log.d(
                TAG,
                "Using in-app YouTube source for ${summarizeUrl(youtubeUrl)} " +
                    "(audioPresent=${!localSource.audioUrl.isNullOrBlank()})"
            )
            return localSource
        }

        if (!backendConfigured) return null

        // Fallback to remote trailer resolver if in-app extraction fails.
        Log.w(TAG, "In-app extraction failed, falling back to backend resolver for ${summarizeUrl(youtubeUrl)}")
        val response = trailerApi.getTrailer(youtubeUrl = youtubeUrl, title = title, year = year)
        if (!response.isSuccessful) {
            Log.w(TAG, "Backend trailer fallback failed (${response.code()}) for ${summarizeUrl(youtubeUrl)}")
            return null
        }

        val fallbackUrl = response.body()?.url ?: return null
        if (!isValidUrl(fallbackUrl)) return null

        val fallbackSource = TrailerPlaybackSource(videoUrl = fallbackUrl)
        if (youtubeKey != null) {
            youtubeSourceCache[youtubeKey] = cachedEntry(fallbackSource)
        }
        Log.d(TAG, "Using backend fallback source for ${summarizeUrl(youtubeUrl)}")
        return fallbackSource
    }

    /** Same as [getTrailerPlaybackSourceFromYouTubeUrl], and on a miss says why when YouTube refused the video. */
    suspend fun lookupYouTubeTrailer(
        youtubeUrl: String,
        title: String? = null,
        year: String? = null
    ): YouTubeTrailerLookup {
        val source = getTrailerPlaybackSourceFromYouTubeUrl(youtubeUrl, title, year)
        return YouTubeTrailerLookup(
            source = source,
            unplayable = if (source == null) inAppYouTubeExtractor.unplayableReason(youtubeUrl) else null
        )
    }

    /**
     * Compatibility method for existing callers expecting a single URL.
     */
    suspend fun getTrailerFromYouTubeUrl(
        youtubeUrl: String,
        title: String? = null,
        year: String? = null
    ): String? {
        return getTrailerPlaybackSourceFromYouTubeUrl(
            youtubeUrl = youtubeUrl,
            title = title,
            year = year
        )?.videoUrl
    }

    /** Null when a request failed, so an empty list always means TMDB has no videos. */
    private suspend fun fetchTmdbVideos(
        tmdbId: Int,
        mediaType: String?,
        language: String
    ): List<TmdbVideoResult>? = when (mediaType) {
        "movie" -> fetchTmdbMovieVideos(tmdbId, language)
        "tv" -> fetchTmdbTvVideos(tmdbId, language)
        else -> {
            val movie = fetchTmdbMovieVideos(tmdbId, language)
            val tv = fetchTmdbTvVideos(tmdbId, language)
            if ((movie == null || tv == null) && movie.isNullOrEmpty() && tv.isNullOrEmpty()) {
                null
            } else {
                movie.orEmpty() + tv.orEmpty()
            }
        }
    }

    private suspend fun fetchTmdbMovieVideos(tmdbId: Int, preferredLanguage: String): List<TmdbVideoResult>? {
        val localized = fetchTmdbMovieVideosOnce(tmdbId, preferredLanguage)
        if (!localized.isNullOrEmpty() || preferredLanguage.equals(TMDB_TRAILER_FALLBACK_LANGUAGE, ignoreCase = true)) {
            return localized
        }
        Log.d(TAG, "TMDB movie videos localized miss for $tmdbId ($preferredLanguage), retrying $TMDB_TRAILER_FALLBACK_LANGUAGE")
        return mergeLanguageFallback(localized, fetchTmdbMovieVideosOnce(tmdbId, TMDB_TRAILER_FALLBACK_LANGUAGE))
    }

    private suspend fun fetchTmdbTvVideos(tmdbId: Int, preferredLanguage: String): List<TmdbVideoResult>? {
        val localized = fetchTmdbTvVideosOnce(tmdbId, preferredLanguage)
        if (!localized.isNullOrEmpty() || preferredLanguage.equals(TMDB_TRAILER_FALLBACK_LANGUAGE, ignoreCase = true)) {
            return localized
        }
        Log.d(TAG, "TMDB tv videos localized miss for $tmdbId ($preferredLanguage), retrying $TMDB_TRAILER_FALLBACK_LANGUAGE")
        return mergeLanguageFallback(localized, fetchTmdbTvVideosOnce(tmdbId, TMDB_TRAILER_FALLBACK_LANGUAGE))
    }

    private fun mergeLanguageFallback(
        localized: List<TmdbVideoResult>?,
        fallback: List<TmdbVideoResult>?
    ): List<TmdbVideoResult>? = when {
        fallback == null -> null
        fallback.isEmpty() && localized == null -> null
        else -> fallback
    }

    private suspend fun fetchTmdbMovieVideosOnce(tmdbId: Int, language: String): List<TmdbVideoResult>? {
        return try {
            val response = tmdbApi.getMovieVideos(
                movieId = tmdbId,
                apiKey = tmdbService.apiKey(),
                language = language,
                alsoLanguages = TrailerRegions.asked(language)
            )
            if (!response.isSuccessful) {
                Log.w(TAG, "TMDB movie videos request failed ($tmdbId/$language): ${response.code()}")
                null
            } else {
                response.body()?.results.orEmpty()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "TMDB movie videos error ($tmdbId/$language): ${e.message}")
            null
        }
    }

    private suspend fun fetchTmdbTvVideosOnce(tmdbId: Int, language: String): List<TmdbVideoResult>? {
        return try {
            val response = tmdbApi.getTvVideos(
                tvId = tmdbId,
                apiKey = tmdbService.apiKey(),
                language = language,
                alsoLanguages = TrailerRegions.asked(language)
            )
            if (!response.isSuccessful) {
                Log.w(TAG, "TMDB tv videos request failed ($tmdbId/$language): ${response.code()}")
                null
            } else {
                response.body()?.results.orEmpty()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "TMDB tv videos error ($tmdbId/$language): ${e.message}")
            null
        }
    }

    private suspend fun getPreferredTmdbTrailerLanguage(): String {
        val rawLanguage = runCatching { tmdbSettingsDataStore.settings.first().language }.getOrNull()
        return normalizeTmdbTrailerLanguage(rawLanguage)
    }

    private fun isValidUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        return url.startsWith("http://") || url.startsWith("https://")
    }

    private fun summarizeUrl(url: String): String {
        return runCatching {
            val uri = URI(url)
            val host = uri.host ?: "unknown-host"
            val path = uri.path ?: "/"
            "$host$path"
        }.getOrDefault(url.take(80))
    }

    private fun obfuscateYoutubeKey(key: String): String {
        if (key.length <= 4) return "****"
        return "***${key.takeLast(4)}"
    }

    private fun cachedEntry(source: TrailerPlaybackSource) =
        CachedTrailerPlaybackSource(playbackSource = source, cachedAt = Instant.now(clock))

    private fun freshEntry(
        map: ConcurrentHashMap<String, CachedTrailerPlaybackSource>,
        key: String
    ): TrailerPlaybackSource? {
        val cached = map[key] ?: return null
        val now = Instant.now(clock)
        val stale = isTrailerSourceStale(cached.playbackSource, cached.cachedAt, now) ||
            !TrailerSourceExpiry.isUsable(cached.playbackSource, now.toEpochMilli()) ||
            TrailerPlaybackFailures.hasFailed(cached.playbackSource.videoUrl)
        if (!stale) return cached.playbackSource
        map.remove(key, cached)
        return null
    }

    fun clearCache() {
        cache.clear()
        youtubeSourceCache.clear()
    }

    private data class CachedTrailerPlaybackSource(
        val playbackSource: TrailerPlaybackSource,
        val cachedAt: Instant
    )
}

data class TrailerLookupResult(
    val source: TrailerPlaybackSource?,
    val definiteMiss: Boolean = false,
    /** YouTube itself turned down every video that was tried (sign-in, age limit, removed). */
    val refused: Boolean = false,
    /** YouTube asked this device to sign in or is rate limiting it: nothing about the title itself. */
    val youTubeBlocked: Boolean = false,
    val signInDemanded: Boolean = false
) {
    companion object {
        val DEFINITE_MISS = TrailerLookupResult(null, definiteMiss = true)
    }
}

data class YouTubeTrailerLookup(
    val source: TrailerPlaybackSource?,
    val unplayable: YouTubeUnplayableReason? = null
)

internal fun normalizeTmdbTrailerLanguage(language: String?): String {
    val normalized = language
        ?.trim()
        ?.replace('_', '-')
        ?.takeIf { it.isNotBlank() }
        ?: return TMDB_TRAILER_FALLBACK_LANGUAGE

    val formatted = if (normalized.contains('-')) {
        val parts = normalized.split("-", limit = 2)
        val locale = parts[0].lowercase()
        val region = parts.getOrNull(1)?.uppercase()?.takeIf { it.isNotBlank() }
        if (region != null) "$locale-$region" else locale
    } else {
        normalized.lowercase()
    }

    if (formatted == "en") return TMDB_TRAILER_FALLBACK_LANGUAGE

    // Map codes unsupported by TMDB to their closest equivalent
    return when (formatted) {
        "es-419" -> "es-MX"
        else -> formatted
    }
}

internal fun normalizeTmdbMediaType(type: String?): String? {
    return when (type?.lowercase()) {
        "movie", "film" -> "movie"
        "tv", "series", "show", "tvshow" -> "tv"
        else -> null
    }
}

/**
 * Ranks candidates for the user's chosen TMDB trailer language first (e.g. "en-US",
 * "fr-FR"), falling back to English as a safety net when nothing matches that
 * language, and only then to whatever else is available. For a language with more
 * than one region the viewer's own comes first, see [TrailerRegions].
 */
internal fun rankTmdbVideoCandidates(
    results: List<TmdbVideoResult>,
    preferredLanguageCode: String = TMDB_TRAILER_FALLBACK_LANGUAGE
): List<TmdbVideoResult> {
    val preferredLanguage = preferredLanguageCode.substringBefore('-').lowercase()

    fun languageRank(iso6391: String?): Int {
        val lang = iso6391?.trim()?.lowercase()
        return when {
            lang == preferredLanguage -> 0
            lang == "en" -> 1
            else -> 2
        }
    }

    return results
        .asSequence()
        .filter { (it.site ?: "").equals("YouTube", ignoreCase = true) }
        .filter { !it.key.isNullOrBlank() }
        .filter {
            val normalizedType = it.type?.trim()?.lowercase()
            normalizedType == "trailer" || normalizedType == "teaser"
        }
        .distinctBy { it.key }
        .sortedWith(
            compareBy<TmdbVideoResult> { videoTypePriority(it.type) }
                .thenBy { languageRank(it.iso6391) }
                .thenBy { if (it.official == true) 0 else 1 }
                .thenByDescending { it.size ?: 0 }
                .thenByDescending { parsePublishedAtEpoch(it.publishedAt) }
        )
        .toList()
        .let { TrailerRegions.ownFirst(it, preferredLanguageCode) }
}

private fun videoTypePriority(type: String?): Int {
    return when (type?.trim()?.lowercase()) {
        "trailer" -> 0
        "teaser" -> 1
        else -> 2
    }
}

private fun parsePublishedAtEpoch(value: String?): Long {
    if (value.isNullOrBlank()) return Long.MIN_VALUE
    return runCatching { Instant.parse(value).toEpochMilli() }.getOrDefault(Long.MIN_VALUE)
}
