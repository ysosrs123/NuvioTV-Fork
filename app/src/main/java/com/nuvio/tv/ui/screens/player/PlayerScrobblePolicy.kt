package com.nuvio.tv.ui.screens.player

import androidx.media3.common.Player
import com.nuvio.tv.core.player.PlaceholderStreamPolicy
import com.nuvio.tv.core.tracking.TRACKING_COMPLETION_BAR_PERCENT
import com.nuvio.tv.core.tracking.TrackingScrobbleAction

internal fun trackingActionForNonPlayingState(playbackState: Int): TrackingScrobbleAction? = when (playbackState) {
    Player.STATE_BUFFERING -> null
    Player.STATE_ENDED, Player.STATE_IDLE -> TrackingScrobbleAction.STOP
    else -> TrackingScrobbleAction.PAUSE
}

/**
 * Whether a pause is worth reporting.
 *
 * An active session owns its playback below and above the bar, and a playback that only ever got its
 * start above the bar is reported by the tracker that took that start, so its pause goes out too and
 * the tracker learns where the user stopped.
 */
internal fun shouldSendPauseScrobble(
    hasActiveScrobble: Boolean,
    hasStartAboveCompletionBar: Boolean,
    progressPercent: Float
): Boolean = progressPercent in 0f..100f && (hasActiveScrobble || hasStartAboveCompletionBar)

/**
 * Whether a stop is worth reporting.
 *
 * Same as the pause, plus the rule the completion bar already had: a stop above the bar stands on
 * its own, because that is where a viewing ends and the trackers have to hear about the finish.
 */
internal fun shouldSendStopScrobble(
    hasActiveScrobble: Boolean,
    hasStartAboveCompletionBar: Boolean,
    progressPercent: Float
): Boolean = hasActiveScrobble || hasStartAboveCompletionBar ||
    progressPercent >= TRACKING_COMPLETION_BAR_PERCENT

internal fun shouldSendStopWhenLeftPaused(
    hasPausedScrobble: Boolean,
    hasActiveScrobble: Boolean,
    progressPercent: Float
): Boolean = hasPausedScrobble && !hasActiveScrobble && progressPercent in 0f..<80f

/** A film, or an episode of a series: real streams of these are never under about 2 minutes. */
internal fun isFilmOrEpisode(contentType: String?, season: Int?, episode: Int?): Boolean {
    val type = contentType?.trim()?.lowercase() ?: return false
    if (type == "movie") return true
    return type in listOf("series", "tv", "anime") && season != null && episode != null
}

/** A numbered episode of a series, as opposed to a film. */
internal fun isEpisode(contentType: String?, season: Int?, episode: Int?): Boolean =
    isFilmOrEpisode(contentType, season, episode) && contentType?.trim()?.lowercase() != "movie"

/**
 * No scrobbles and no thumbnails: the stream was rejected as an error card, or a film or
 * episode plays a stream under about 2 minutes. [playerDurationMs] is the player's own length
 * for this stream, not the longest one seen, which a failed attempt of a real file can leave behind.
 */
internal fun isErrorCardPlayback(
    placeholderRejected: Boolean,
    filmOrEpisode: Boolean,
    playerDurationMs: Long
): Boolean = placeholderRejected || (filmOrEpisode && isShortPlaceholderDuration(playerDurationMs))

/**
 * No progress, no scrobbles and no watched mark: an error card as above, or a film or episode stream far
 * shorter than the title. [longestDurationMs] is the longest length this playback has shown, which a retry
 * that lands on a provider's error clip keeps from the real file; [expectedRuntimeMs] is the title's runtime.
 */
internal fun isPlaceholderPlayback(
    placeholderRejected: Boolean,
    filmOrEpisode: Boolean,
    playerDurationMs: Long,
    longestDurationMs: Long,
    expectedRuntimeMs: Long?
): Boolean {
    if (isErrorCardPlayback(placeholderRejected, filmOrEpisode, playerDurationMs)) return true
    if (!filmOrEpisode || playerDurationMs <= 0L) return false
    if (playerDurationMs < MAX_PLACEHOLDER_LENGTH_MS &&
        playerDurationMs < longestDurationMs / PLACEHOLDER_LENGTH_DIVISOR
    ) return true
    val verdict = PlaceholderStreamPolicy.evaluate(
        contentLengthBytes = null,
        durationMs = playerDurationMs,
        expectedRuntimeMs = expectedRuntimeMs
    )
    return verdict is PlaceholderStreamPolicy.Verdict.Reject &&
        verdict.reason == PlaceholderStreamPolicy.Reason.ImplausibleDuration
}

private const val PLACEHOLDER_LENGTH_DIVISOR = 10L
private const val MAX_PLACEHOLDER_LENGTH_MS = 10L * 60_000L

/** When a placeholder film or episode stream ends, the sources list opens once, unless an error already shows. */
internal fun shouldOfferSourcesWhenPlaceholderEnds(
    placeholderPlayback: Boolean,
    alreadyHandled: Boolean,
    hasError: Boolean,
    filmOrEpisode: Boolean
): Boolean = placeholderPlayback && filmOrEpisode && !alreadyHandled && !hasError

/**
 * Whether a stop goes only to the trackers that take sessionless reports.
 *
 * A playback that never opened a session below the bar began past it, so the viewing it finishes was
 * counted already, where the earlier playback stopped at or above the bar. Trakt and MDBList record a
 * watch on every stop from the bar up, so hearing this stop they would count the same viewing twice.
 * A seek back below the bar opens a session, and the stop of that playback is a viewing of its own.
 *
 * Below the bar, the stop of a playback whose start went out above it is only where the user left it.
 */
internal fun isSessionlessStop(
    hasOpenedSession: Boolean,
    hasActiveScrobble: Boolean,
    hasStartAboveCompletionBar: Boolean,
    progressPercent: Float
): Boolean = !hasOpenedSession ||
    (!hasActiveScrobble && hasStartAboveCompletionBar && progressPercent < TRACKING_COMPLETION_BAR_PERCENT)

/**
 * Whether a playback that began above the completion bar still needs its start sent.
 *
 * Below the bar the start is the session the rest of the playback is reported through, and that path
 * owns it. Above the bar the start is only a "watching now" report, sent once per playback stretch:
 * a pause clears the mark, so the resume after the pause sends one again and the tracker sees the
 * playback continue.
 */
internal fun shouldSendStartAboveCompletionBar(
    hasSentAboveCompletionBar: Boolean,
    progressPercent: Float
): Boolean =
    progressPercent.toDouble() >= TRACKING_COMPLETION_BAR_PERCENT && !hasSentAboveCompletionBar
