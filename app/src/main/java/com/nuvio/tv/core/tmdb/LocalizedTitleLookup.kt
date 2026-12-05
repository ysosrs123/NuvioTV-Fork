package com.nuvio.tv.core.tmdb

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

internal data class TitleLookupKey(val source: String, val id: String, val tv: Boolean)

/** Titles in the TMDB language for lists that come from trackers, which only send English titles. */
@Singleton
class LocalizedTitleLookup internal constructor(
    private val fetch: suspend (key: TitleLookupKey, language: String) -> String?
) {
    @Inject
    constructor(tmdbApi: TmdbApi) : this({ key, language -> fetchFromTmdb(tmdbApi, key, language) })

    private val cache = ConcurrentHashMap<String, String>()

    suspend fun translate(items: List<MetaPreview>, language: String): List<MetaPreview> {
        val tmdbLanguage = tmdbLanguageOrNull(language) ?: return items
        val semaphore = Semaphore(MAX_PARALLEL)
        return coroutineScope {
            items.map { item ->
                async {
                    val key = lookupKey(item) ?: return@async item
                    val title = semaphore.withPermit { titleFor(key, tmdbLanguage) }
                    if (title.isNullOrBlank() || title == item.name) item else item.copy(name = title)
                }
            }.awaitAll()
        }
    }

    private suspend fun titleFor(key: TitleLookupKey, language: String): String? {
        val cacheKey = "${key.source}:${key.id}:${if (key.tv) "tv" else "movie"}:$language"
        cache[cacheKey]?.let { return it.ifEmpty { null } }
        val title = try {
            fetch(key, language)?.trim().orEmpty()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        }
        if (cache.size >= MAX_CACHED) cache.clear()
        cache[cacheKey] = title
        return title.ifEmpty { null }
    }

    internal companion object {
        const val MAX_PARALLEL = 3
        private const val MAX_CACHED = 2_000

        /** Null when no lookups are wanted: English (or no language) and 1 GB boxes. */
        fun wantedLanguage(language: String?, oneGbBox: Boolean): String? =
            if (oneGbBox) null else tmdbLanguageOrNull(language)

        fun tmdbLanguageOrNull(language: String?): String? {
            val raw = language?.trim()?.replace('_', '-')?.takeIf { it.isNotBlank() } ?: return null
            val parts = raw.split("-")
            val base = parts[0].lowercase(Locale.US)
            if (base == "en") return null
            val normalized = if (parts.size == 2) "$base-${parts[1].uppercase(Locale.US)}" else raw.lowercase(Locale.US)
            return if (normalized == "es-419") "es-MX" else normalized
        }

        fun lookupKey(item: MetaPreview): TitleLookupKey? {
            val tv = when (item.type) {
                ContentType.MOVIE -> false
                ContentType.SERIES, ContentType.TV -> true
                else -> return null
            }
            val id = item.id.trim()
            if (id.startsWith("tmdb:", ignoreCase = true)) {
                id.substringAfter(':').substringBefore(':').toIntOrNull()?.let { return TitleLookupKey("tmdb", it.toString(), tv) }
            }
            val imdb = id.takeIf { it.startsWith("tt") }?.substringBefore(':')
                ?: item.imdbId?.trim()?.takeIf { it.startsWith("tt") }
            return imdb?.let { TitleLookupKey("imdb", it, tv) }
        }

        private suspend fun fetchFromTmdb(api: TmdbApi, key: TitleLookupKey, language: String): String? {
            val apiKey = BuildConfig.TMDB_API_KEY
            return if (key.source == "tmdb") {
                val id = key.id.toInt()
                val response = if (key.tv) api.getTvDetails(id, apiKey, language) else api.getMovieDetails(id, apiKey, language)
                if (response.code() == 404) return null
                check(response.isSuccessful) { "TMDB ${response.code()}" }
                response.body()?.let { if (key.tv) it.name else it.title }
            } else {
                val response = api.findByExternalId(key.id, apiKey, "imdb_id", language)
                check(response.isSuccessful) { "TMDB ${response.code()}" }
                val body = response.body() ?: return null
                val match = if (key.tv) body.tvResults?.firstOrNull() else body.movieResults?.firstOrNull()
                match?.let { if (key.tv) it.name else it.title }
            }
        }
    }
}
