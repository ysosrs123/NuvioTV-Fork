package com.nuvio.tv.data.trailer

import com.nuvio.tv.core.tmdb.TmdbService
import java.time.Instant
import kotlinx.coroutines.CancellationException

internal const val TRAILER_PREVIEW_RETRY_WINDOW_MS = 10 * 60_000L
internal const val TRAILER_PREVIEW_SHORT_MISS_WINDOW_MS = 2 * 60_000L
private const val TRAILER_PREVIEW_MAX_YT_IDS = 3
private const val TRAILER_PREVIEW_LOOKUP_HEAD_START_MS = 2_200L
private const val TRAILER_PREVIEW_LOOKUP_MIN_SETTLE_MS = 350L
private const val TRAILER_PREVIEW_LOOKUP_MAX_SETTLE_MS = 1_100L

/**
 * How long a title stays focused before its trailer is looked up. The trailer can only show after
 * [showAfterMs], so the lookup starts as late as still leaves it time to be ready by then.
 */
internal fun trailerPreviewLookupSettleMs(showAfterMs: Long): Long =
    (showAfterMs - TRAILER_PREVIEW_LOOKUP_HEAD_START_MS)
        .coerceIn(TRAILER_PREVIEW_LOOKUP_MIN_SETTLE_MS, TRAILER_PREVIEW_LOOKUP_MAX_SETTLE_MS)

/** [rememberMiss] is set when nothing exists to try or YouTube refused it, never for timeouts or rate limits. */
internal data class TrailerPreviewLookup(
    val source: TrailerPlaybackSource?,
    val rememberMiss: Boolean = false
)

internal fun trailerPreviewYtIds(ids: List<String>): List<String> =
    ids.mapNotNull(::youTubeVideoIdOf).distinct().take(TRAILER_PREVIEW_MAX_YT_IDS)

internal fun isTrailerPreviewMissFresh(missedAtMs: Long, nowMs: Long): Boolean =
    nowMs - missedAtMs < TRAILER_PREVIEW_RETRY_WINDOW_MS

internal fun isTrailerPreviewLinkExpired(videoUrl: String, audioUrl: String?, now: Instant): Boolean =
    isTrailerUrlExpired(videoUrl, now) || (audioUrl != null && isTrailerUrlExpired(audioUrl, now))

/** The time to store for a miss: one that may pass (timeout, failed request) is tried again after two minutes. */
internal fun trailerPreviewMissTimestamp(definite: Boolean, nowMs: Long): Long =
    if (definite) nowMs else nowMs - (TRAILER_PREVIEW_RETRY_WINDOW_MS - TRAILER_PREVIEW_SHORT_MISS_WINDOW_MS)

/** A link that fails in the player is looked up once more; a second failure inside the window is a miss. */
internal fun shouldRetryTrailerPreviewAfterFailure(lastRetryAtMs: Long?, nowMs: Long): Boolean =
    lastRetryAtMs == null || nowMs - lastRetryAtMs >= TRAILER_PREVIEW_RETRY_WINDOW_MS

/**
 * Whether [itemId]'s failed link is looked up again, and notes it in [retriedAt] if so. A video YouTube
 * refused gets a retry of its own, so IMDb is still asked when the fresh link was the one refused.
 */
internal fun retryTrailerPreviewAfterFailure(
    retriedAt: MutableMap<String, Long>,
    itemId: String,
    failedUrl: String,
    nowMs: Long
): Boolean {
    val refusedKey = "$itemId|refused"
    val refused = TrailerPlaybackFailures.wasRefused(failedUrl)
    val retry = shouldRetryTrailerPreviewAfterFailure(retriedAt[itemId], nowMs) ||
        (refused && shouldRetryTrailerPreviewAfterFailure(retriedAt[refusedKey], nowMs))
    if (retry) {
        retriedAt[itemId] = nowMs
        if (refused) retriedAt[refusedKey] = nowMs
    }
    return retry
}

/** [refused] is set when YouTube turned down every id, never while it is resting. */
internal data class OwnTrailerLookup(val source: TrailerPlaybackSource?, val refused: Boolean)

/**
 * The title's own YouTube ids, in order. When YouTube is resting, shows the bot check on the way or
 * refused this title's video before, IMDb's trailer for [standInImdbId] takes their place. A title
 * without ids gets nothing.
 */
internal suspend fun lookupOwnTrailers(
    trailerService: TrailerService,
    ytIds: List<String>,
    standInImdbId: String?,
    title: String?,
    year: String?
): OwnTrailerLookup {
    val titleId = "yt:${ytIds.firstOrNull()}"
    if (TrailerPlaybackFailures.isTitleRefused(titleId)) {
        standInImdbId?.let { trailerService.lookupImdbStandIn(it) }?.let { return OwnTrailerLookup(it, refused = false) }
    }
    var refused = true
    for (ytId in ytIds) {
        if (trailerService.isYouTubeResting()) break
        val own = trailerService.lookupYouTubeTrailer(
            youtubeUrl = "https://www.youtube.com/watch?v=$ytId",
            title = title,
            year = year
        )
        own.source?.takeIf { it.videoUrl.isNotBlank() }?.let {
            TrailerPlaybackFailures.noteYouTubeLink(it.videoUrl, titleId)
            return OwnTrailerLookup(it, refused = false)
        }
        if (own.unplayable == null) refused = false
    }
    if (ytIds.isEmpty() || !trailerService.isYouTubeResting()) return OwnTrailerLookup(null, refused)
    return OwnTrailerLookup(standInImdbId?.let { trailerService.lookupImdbStandIn(it) }, refused = false)
}

/** The trailer lookup behind every card preview: TMDB (or IMDb) first, then the item's direct trailer links, then its own trailer ids. */
internal suspend fun lookupTrailerPreview(
    trailerService: TrailerService,
    tmdbService: TmdbService,
    itemId: String,
    apiType: String,
    title: String,
    year: String?,
    imdbId: String?,
    ytIds: List<String>,
    directUrls: List<String> = emptyList()
): TrailerPreviewLookup {
    val nativeImdbId = imdbId?.takeIf { it.matches(Regex("tt\\d+")) }
        ?: itemId.takeIf { it.matches(Regex("tt\\d+")) }
    val tmdbId = nativeImdbId ?: try {
        tmdbService.ensureTmdbId(itemId, apiType, fallbackImdbId = imdbId)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    val lookup = trailerService.lookupTrailer(
        title = title,
        year = year,
        tmdbId = tmdbId,
        type = apiType
    )
    if (!lookup.source?.videoUrl.isNullOrBlank()) return TrailerPreviewLookup(lookup.source)
    directUrls.firstOrNull { it.isNotBlank() }?.let { url ->
        return TrailerPreviewLookup(TrailerPlaybackSource(videoUrl = url))
    }

    // Any other miss has already been to IMDb.
    val own = lookupOwnTrailers(trailerService, ytIds, nativeImdbId.takeIf { lookup.definiteMiss }, title, year)
    val nothingToTry = lookup.definiteMiss && ytIds.isEmpty()
    val allRefused = (lookup.refused || lookup.definiteMiss) && own.refused &&
        (lookup.refused || ytIds.isNotEmpty())
    return TrailerPreviewLookup(
        source = own.source,
        rememberMiss = own.source == null && (nothingToTry || allRefused)
    )
}
