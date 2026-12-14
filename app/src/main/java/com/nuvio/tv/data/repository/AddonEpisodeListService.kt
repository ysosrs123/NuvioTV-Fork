package com.nuvio.tv.data.repository

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.repository.MetaRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Episode lists as the installed addons number them, for remapping episodes between the addon's
 * numbering and a tracking provider's own numbering.
 */
@Singleton
class AddonEpisodeListService @Inject constructor(
    private val metaRepository: MetaRepository
) {
    internal companion object {
        /** A show no addon numbered is asked again after this long, not on every Continue Watching update. */
        const val MISS_RETRY_MS = 10 * 60_000L
        /** A lookup that timed out, failed or was rate limited is tried again sooner. */
        const val FAILED_RETRY_MS = 60_000L
        const val MAX_REMEMBERED_MISSES = 256
    }

    internal var nowMs: () -> Long = System::currentTimeMillis
    private val cacheMutex = Mutex()
    private val episodesCache = mutableMapOf<String, List<EpisodeMappingEntry>>()
    private val missRetryAtMs = LinkedHashMap<String, Long>()

    private class SeriesMetaLookup(val meta: Meta?, val definiteMiss: Boolean)
    // In-flight dedup: prevents multiple concurrent coroutines from fetching
    // the same show's addon episodes simultaneously.
    private val episodesInFlight = mutableMapOf<String, CompletableDeferred<List<EpisodeMappingEntry>>>()

    /**
     * Pre-fetches addon episode data for [contentIds] so that later lookups hit the cache.
     * Limits concurrency to [concurrency].
     */
    internal suspend fun prefetch(
        contentIds: List<String>,
        concurrency: Int = 8
    ) {
        val unique = contentIds.distinct()
        if (unique.isEmpty()) return
        val semaphore = Semaphore(concurrency)
        supervisorScope {
            unique.forEach { contentId ->
                launch {
                    try {
                        semaphore.withPermit {
                            episodes(contentId, "series")
                        }
                    } catch (_: Exception) {
                        // Individual prefetch failures are non-fatal. The mapping phase
                        // will retry or proceed without cached data for this show.
                    }
                }
            }
        }
    }

    internal suspend fun episodes(
        contentId: String,
        contentType: String
    ): List<EpisodeMappingEntry> {
        val cacheKey = cacheKey(contentId, contentType)

        // Fast path: cache hit, or a recent miss
        cacheMutex.withLock {
            episodesCache[cacheKey]?.let { return it }
            if (isRecentMiss(cacheKey)) return emptyList()
        }

        // Dedup: if another coroutine is already fetching this show, await its result.
        val existingDeferred = cacheMutex.withLock { episodesInFlight[cacheKey] }
        if (existingDeferred != null) {
            return try { existingDeferred.await() } catch (_: Exception) { emptyList() }
        }

        // Register ourselves as the in-flight fetcher.
        val deferred = CompletableDeferred<List<EpisodeMappingEntry>>()
        val weOwn = cacheMutex.withLock {
            // Double-check: cache or another flight may have appeared while we waited.
            episodesCache[cacheKey]?.let { return it }
            if (episodesInFlight.containsKey(cacheKey)) {
                false
            } else {
                episodesInFlight[cacheKey] = deferred
                true
            }
        }
        if (!weOwn) {
            val other = cacheMutex.withLock { episodesInFlight[cacheKey] }
            return try { other?.await() ?: emptyList() } catch (_: Exception) { emptyList() }
        }

        return try {
            val lookup = fetchSeriesMeta(contentId, contentType)
            val episodes = lookup.meta?.videos?.toEpisodeMappingEntries() ?: emptyList()
            cacheMutex.withLock {
                if (episodes.isNotEmpty()) {
                    episodesCache[cacheKey] = episodes
                    missRetryAtMs.remove(cacheKey)
                } else {
                    rememberMiss(cacheKey, if (lookup.definiteMiss) MISS_RETRY_MS else FAILED_RETRY_MS)
                }
            }
            deferred.complete(episodes)
            episodes
        } catch (e: kotlinx.coroutines.CancellationException) {
            deferred.completeExceptionally(e)
            throw e
        } catch (e: Exception) {
            cacheMutex.withLock { rememberMiss(cacheKey, FAILED_RETRY_MS) }
            deferred.completeExceptionally(e)
            emptyList()
        } finally {
            cacheMutex.withLock { episodesInFlight.remove(cacheKey) }
        }
    }

    private fun isRecentMiss(cacheKey: String): Boolean {
        val retryAt = missRetryAtMs[cacheKey] ?: return false
        if (nowMs() < retryAt) return true
        missRetryAtMs.remove(cacheKey)
        return false
    }

    private fun rememberMiss(cacheKey: String, retryAfterMs: Long) {
        missRetryAtMs.remove(cacheKey)
        missRetryAtMs[cacheKey] = nowMs() + retryAfterMs
        while (missRetryAtMs.size > MAX_REMEMBERED_MISSES) {
            missRetryAtMs.remove(missRetryAtMs.keys.first())
        }
    }

    private fun cacheKey(contentId: String, contentType: String): String {
        return "${contentType.trim().lowercase()}|${contentId.trim()}"
    }

    private suspend fun fetchSeriesMeta(contentId: String, contentType: String): SeriesMetaLookup {
        val typeCandidates = buildList {
            val normalized = contentType.lowercase()
            if (normalized.isNotBlank()) add(normalized)
            if (normalized in listOf("series", "tv")) {
                add("series")
                add("tv")
            }
        }.distinct()
        if (typeCandidates.isEmpty()) return SeriesMetaLookup(null, definiteMiss = true)

        val idCandidates = buildList {
            add(contentId)
            if (contentId.startsWith("tmdb:")) add(contentId.substringAfter(':'))
            if (contentId.startsWith("trakt:")) add(contentId.substringAfter(':'))
        }.distinct()

        var definiteMiss = true
        for (type in typeCandidates) {
            for (candidateId in idCandidates) {
                val result = try {
                    withTimeoutOrNull(8000) {
                        metaRepository.getMetaFromAllAddons(type = type, id = candidateId)
                            .dropWhile { it is NetworkResult.Loading }
                            .firstOrNull()
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                when (result) {
                    is NetworkResult.Success -> if (result.data.videos.any { it.season != null && it.episode != null }) {
                        return SeriesMetaLookup(result.data, definiteMiss = false)
                    }
                    is NetworkResult.Error -> if (result.code != NetworkResult.META_NOT_FOUND_CODE) definiteMiss = false
                    else -> definiteMiss = false
                }
            }
        }
        return SeriesMetaLookup(null, definiteMiss)
    }

    private fun List<Video>.toEpisodeMappingEntries(): List<EpisodeMappingEntry> {
        return asSequence()
            .mapNotNull { video ->
                val season = video.season ?: return@mapNotNull null
                val episode = video.episode ?: return@mapNotNull null
                if (season <= 0) return@mapNotNull null
                EpisodeMappingEntry(
                    season = season,
                    episode = episode,
                    title = video.title,
                    videoId = video.id.takeIf { it.isNotBlank() },
                    airedAtMs = parseEpisodeAiredAtMs(video.released)
                )
            }
            .distinctBy { it.videoId ?: "${it.season}:${it.episode}" }
            .sortedWith(compareBy(EpisodeMappingEntry::season, EpisodeMappingEntry::episode))
            .toList()
    }
}
