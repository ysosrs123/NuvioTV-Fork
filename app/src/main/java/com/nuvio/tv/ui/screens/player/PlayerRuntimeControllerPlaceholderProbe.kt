package com.nuvio.tv.ui.screens.player

import android.util.Log
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import com.nuvio.tv.core.player.PlaceholderStreamPolicy
import com.nuvio.tv.core.report.PlaybackRecorder
import com.nuvio.tv.core.report.RecorderEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * File-local. PlayerRuntimeController.TAG lives in a companion object and is not
 * in scope for a top-level extension function, while a top-level private TAG in
 * PlayerRuntimeControllerTorrent.kt is a resolution candidate for this package and
 * then fails the visibility check. Declaring our own is the pattern that file uses.
 * The string is deliberately unchanged so existing logcat filters keep working.
 */
private const val TAG = "PlayerViewModel"

/**
 * Evaluates the placeholder gate once per play and logs its inputs and verdict.
 *
 * PlaceholderStreamPolicy mostly needs an expected runtime, and runtime is only present
 * when the stream screen resolved one before the press. On the direct-autoplay
 * path the overlay may hand off before loadMetadataIfNeeded completes, which
 * leaves only the size-against-length check, since a null runtime means "do not judge".
 * The log line shows, for every entry path (direct autoplay, cached link reuse,
 * manual pick, binge prefetch), whether the runtime arrived.
 *
 * Nothing here changes playback; the caller acts on a Reject through
 * [rejectPlaceholderStream].
 *
 * Upstream: NuvioMedia/NuvioTV. Licensed under GPL-3.0.
 */
internal fun PlayerRuntimeController.probePlaceholderStream(player: ExoPlayer): PlaceholderStreamPolicy.Verdict {
    if (placeholderProbeDone || com.nuvio.tv.core.formatcheck.FormatCheckSession.active) {
        return PlaceholderStreamPolicy.Verdict.Accept
    }
    placeholderProbeDone = true
    if (!noticeCheckApplies()) return PlaceholderStreamPolicy.Verdict.Accept

    val contentLengthBytes = PlaybackByteCounter.contentLengthFor(currentStreamUrl)
    val durationMs = player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
    val expectedRuntimeMs = expectedRuntimeMinutes?.let { it * 60_000L }

    val verdict = PlaceholderStreamPolicy.evaluate(
        contentLengthBytes = contentLengthBytes,
        durationMs = durationMs,
        expectedRuntimeMs = expectedRuntimeMs
    )

    val outcome = when (verdict) {
        is PlaceholderStreamPolicy.Verdict.Accept ->
            if (expectedRuntimeMs == null) "ACCEPT(no-runtime: bitrate only)" else "ACCEPT"
        is PlaceholderStreamPolicy.Verdict.Reject ->
            "WOULD_REJECT(${verdict.reason}: ${verdict.detail})"
    }

    notePlaceholderLine(
        "PLACEHOLDER_PROBE verdict=$outcome " +
            "contentLength=${contentLengthBytes ?: -1} " +
            "durationMs=${durationMs ?: -1} " +
            "expectedRuntimeMin=${expectedRuntimeMinutes ?: -1}"
    )

    return verdict
}

/** Main thread. The size rule run on the first response, before the player reaches READY. */
internal fun PlayerRuntimeController.onFirstMediaLength(url: String, contentLengthBytes: Long) {
    if (url != currentStreamUrl || com.nuvio.tv.core.formatcheck.FormatCheckSession.active || !noticeCheckApplies()) return
    val verdict = PlaceholderStreamPolicy.rejectOnFirstLength(
        contentLengthBytes = contentLengthBytes,
        expectedRuntimeMs = expectedRuntimeMinutes?.let { it * 60_000L },
        alreadyDecided = placeholderProbeDone || placeholderRejectedForCurrentStream ||
            hasRenderedFirstFrame || !_uiState.value.error.isNullOrBlank(),
        filmOrEpisode = isFilmOrEpisode(contentType, currentSeason, currentEpisode),
        listedBytes = currentVideoSize
    ) ?: return
    placeholderProbeDone = true
    if (shouldReaskBeforeNotice(
            url = url,
            alreadyReaskedUrl = noticeReaskedUrl,
            filmOrEpisode = isFilmOrEpisode(contentType, currentSeason, currentEpisode)
        )
    ) {
        noticeReaskedUrl = url
        notePlaceholderLine(
            "PLACEHOLDER_PROBE verdict=REASK_ON_FIRST_LENGTH(${verdict.detail}) contentLength=$contentLengthBytes " +
                "askingAgainInMs=$NOTICE_REASK_DELAY_MS",
            keepAcrossReopen = true
        )
        cancelStartupWatchdog()
        runCatching { _exoPlayer?.stop() }
        streamCacheKey?.let { key -> scope.launch { streamLinkCacheDataStore.remove(key) } }
        noticeReaskJob?.cancel()
        noticeReaskJob = scope.launch {
            delay(NOTICE_REASK_DELAY_MS)
            if (url != currentStreamUrl || hasRenderedFirstFrame || placeholderRejectedForCurrentStream) return@launch
            scheduleDeferredPlayerReinitialize(fromPositionMs = 0L)
        }
        return
    }
    notePlaceholderLine(
        "PLACEHOLDER_PROBE verdict=REJECT_ON_FIRST_LENGTH(${verdict.detail}) contentLength=$contentLengthBytes"
    )
    rejectPlaceholderStream(verdict)
}

internal const val NOTICE_REASK_DELAY_MS = 3_000L

/** Media servers and live channels never send a notice video in place of the film. */
internal fun PlayerRuntimeController.noticeCheckApplies(): Boolean = !isServerOrLiveStream()

/** How long a too-short duration has to hold during playback before the stream counts as a notice. */
internal const val NOTICE_DURATION_HOLD_MS = 3_000L

/** A duration read once can be an early, partial figure; the verdict stands only when it still holds [NOTICE_DURATION_HOLD_MS] later. */
internal fun placeholderDurationHeld(rejectSinceMs: Long, nowMs: Long): Boolean =
    rejectSinceMs > 0L && nowMs - rejectSinceMs >= NOTICE_DURATION_HOLD_MS

/** Logged and kept for reports, which otherwise carry nothing from an open that the check stopped. */
internal fun PlayerRuntimeController.notePlaceholderLine(line: String, keepAcrossReopen: Boolean = false) {
    Log.i(TAG, line)
    if (keepAcrossReopen) queuePlaybackRawEventLine(line) else playbackAnalyticsDiagnostics.recordRawEventLine(line)
    PlaybackRecorder.event(RecorderEvent.PLACEHOLDER, line)
}

/**
 * A debrid add-on can answer with its short "not ready" clip while it switches to a cached copy; asked again a few
 * seconds later it hands out the real file. A film or episode from a web link gets one more ask before the card.
 */
internal fun shouldReaskBeforeNotice(url: String, alreadyReaskedUrl: String?, filmOrEpisode: Boolean): Boolean {
    if (!filmOrEpisode || url == alreadyReaskedUrl) return false
    val scheme = url.substringBefore("://", "").lowercase()
    if (scheme != "http" && scheme != "https") return false
    val host = url.substringAfter("://").substringBefore('/').substringBefore(':').lowercase()
    return host != "127.0.0.1" && host != "localhost"
}
