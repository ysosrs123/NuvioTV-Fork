@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.ExoPlayer
import com.nuvio.tv.core.player.AfrSettle
import com.nuvio.tv.core.player.FrameRateUtils
import com.nuvio.tv.core.player.FrameRateUtils.FilmDynamicRange
import com.nuvio.tv.core.player.VideoInterlace
import com.nuvio.tv.data.mediaserver.ServerPlayMethod
import com.nuvio.tv.data.mediaserver.ServerPlaybackSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The display mode switch asked for from the film's own header, about a second before ExoPlayer hands the tracks
 * over: an MKV states its rate at the start, but the tracks only come out after the index at the end is read.
 */
internal object FilmHeaderRate {
    /** Off unless `setprop debug.arc.afr.header 1`. */
    const val PROPERTY = "debug.arc.afr.header"
    /** How long an HDR film stands on its first picture, in ms: `setprop debug.arc.afr.hdrhold 750`. */
    const val HDR_HOLD_PROPERTY = "debug.arc.afr.hdrhold"
    const val HDR_HOLD_MS = 1_500L
    private const val HDR_HOLD_MAX_MS = 5_000L

    fun enabled(property: String?): Boolean = property?.trim() == "1"

    /** Opens a film whose rate is known before it asks the TV; off unless `setprop debug.arc.afr.openfirst 1`. */
    const val OPEN_FIRST_PROPERTY = "debug.arc.afr.openfirst"

    /** Matching the resolution needs the picture's size, and another resolution also what the film carries. */
    fun mayOpenFirst(range: FilmDynamicRange, waitsForRange: Boolean, hasSize: Boolean, needsSize: Boolean): Boolean =
        !(waitsForRange && range == FilmDynamicRange.UNKNOWN) && (hasSize || !(needsSize || waitsForRange))

    fun stillSettling(requestedAtMs: Long, nowMs: Long): Boolean =
        requestedAtMs > 0L && nowMs - requestedAtMs < AfrSettle.MIN_SETTLE_MS

    /** Whether the film's own rate leaves the known one standing. */
    fun agrees(known: FrameRateUtils.FrameRateDetection, rawFps: Float, interlaced: Boolean): Boolean {
        val snapped = FrameRateUtils.snapToStandardRate(rawFps)
        return FrameRateUtils.snapToStandardRate(known.raw) == snapped &&
            !FrameRateUtils.seedMissedFieldRate(interlaced, known.interlaced, snapped)
    }

    fun hdrHoldMs(property: String?): Long =
        property?.trim()?.toLongOrNull()?.coerceIn(0L, HDR_HOLD_MAX_MS) ?: HDR_HOLD_MS

    /**
     * Whether the header alone may drive the switch; if not, the tracks do as before. [waitsForRange]: another
     * resolution may be used, and that needs to know what the film carries.
     */
    fun usable(frameRate: Float, containerMimeType: String?, range: FilmDynamicRange, waitsForRange: Boolean): Boolean =
        (containerMimeType == MimeTypes.VIDEO_MATROSKA || containerMimeType == MimeTypes.VIDEO_WEBM) &&
            FrameRateUtils.isNearStandardRate(frameRate) &&
            !(waitsForRange && range == FilmDynamicRange.UNKNOWN)

    /**
     * What is left of the time an HDR film stands on its first picture. The TV changes to Dolby Vision or HDR at that
     * picture, and an early switch no longer ends late enough to cover the change.
     */
    fun hdrHoldLeftMs(
        holdMs: Long,
        switchedEarly: Boolean,
        range: FilmDynamicRange,
        firstPictureAtMs: Long,
        nowMs: Long
    ): Long {
        if (!switchedEarly || range == FilmDynamicRange.SDR || firstPictureAtMs <= 0L) return 0L
        return (firstPictureAtMs + holdMs - nowMs).coerceAtLeast(0L)
    }
}

/** Where the rate that asks the TV comes from. */
internal enum class RateFrom { KNOWN, HEADER, TRACKS }

/** The film states another rate than the one the TV was asked for before it was opened. */
internal class RateCorrection(val rawFps: Float, val format: Format, val from: RateFrom)

internal fun opensFilmFirst(): Boolean = FilmHeaderRate.enabled(am9SystemProperty(FilmHeaderRate.OPEN_FIRST_PROPERTY))

/** What a media server says about the file it plays as it is; its own scan, so the film's header still checks it. */
internal fun serverRate(session: ServerPlaybackSession?): FrameRateUtils.FrameRateDetection? {
    if (session == null || session.playMethod != ServerPlayMethod.DIRECT_PLAY) return null
    val raw = session.frameRate?.takeIf(FrameRateUtils::isNearStandardRate) ?: return null
    return FrameRateUtils.FrameRateDetection(
        raw = raw,
        snapped = FrameRateUtils.snapToStandardRate(raw),
        videoWidth = session.videoWidth?.takeIf { it > 0 },
        videoHeight = session.videoHeight?.takeIf { it > 0 },
        dynamicRange = session.dynamicRange ?: FilmDynamicRange.UNKNOWN
    )
}

/** For the extractors of one player: each new file gets a listener that is stale once the stream changes. */
internal fun PlayerRuntimeController.filmHeaderListener(): () -> ((Format) -> Unit)? {
    val asks = FilmHeaderRate.enabled(am9SystemProperty(FilmHeaderRate.PROPERTY))
    if (!asks && !opensFilmFirst()) return { null }
    return {
        val generation = afrTrackGeneration
        val listener: (Format) -> Unit = { format ->
            scope.launch(Dispatchers.Main) { if (afrTrackGeneration == generation) onFilmHeader(format, asks) }
        }
        listener
    }
}

private fun PlayerRuntimeController.onFilmHeader(format: Format, asks: Boolean) {
    if (_exoPlayer == null || isReleasingPlayer) return
    if (trackAfrAttemptedForCurrentStream) {
        if (FrameRateUtils.isNearStandardRate(format.frameRate)) {
            checkEarlyRate(format.frameRate, format, RateFrom.HEADER)
        }
        return
    }
    if (!asks) return
    val settings = lastAppliedPlayerSettings ?: return
    if (settings.effectiveTunnelingEnabled) return
    if (!FilmHeaderRate.usable(
            format.frameRate, format.containerMimeType, filmDynamicRange(format), settings.afrAllowOtherSizes
        )
    ) return
    maybeRunTrackFormatAfr(rawFps = format.frameRate, format = format, from = RateFrom.HEADER)
    if (headerRateRaw > 0f) {
        noteEarlyRate("AFR_EARLY: from=header fps=${format.frameRate} switching=$afrTrackSwitchInFlight")
    }
}

/** The film is being opened; the TV switches meanwhile. */
internal fun PlayerRuntimeController.askForKnownRate() {
    val known = knownRate ?: return
    val format = Format.Builder()
        .setWidth(known.videoWidth ?: Format.NO_VALUE)
        .setHeight(known.videoHeight ?: Format.NO_VALUE)
        .setFrameRate(known.raw)
        .build()
    maybeRunTrackFormatAfr(rawFps = known.raw, format = format, from = RateFrom.KNOWN, known = known)
    if (trackAfrAttemptedForCurrentStream) {
        noteEarlyRate("AFR_EARLY: from=${knownFrom.name.lowercase()} fps=${known.raw} switching=$afrTrackSwitchInFlight")
    } else {
        knownRate = null
    }
}

/** The film's header or its tracks against the rate the TV was asked for before them. */
internal fun PlayerRuntimeController.checkEarlyRate(rawFps: Float, format: Format, from: RateFrom) {
    val known = knownRate
    if (known != null && rawFps >= 20f) {
        if (!FilmHeaderRate.agrees(known, rawFps, VideoInterlace.isInterlaced(format))) {
            knownRate = null
            if (knownFrom == KnownFrom.LAST_EPISODE) countLastEpisodeRate(right = false)
            noteEarlyRate("AFR_EARLY: known fps=${known.raw} WRONG, film fps=$rawFps in ${from.name.lowercase()}")
            _uiState.update {
                it.copy(
                    detectedFrameRateRaw = rawFps,
                    detectedFrameRate = FrameRateUtils.snapToStandardRate(rawFps),
                    detectedFrameRateSource = FrameRateSource.TRACK
                )
            }
            val correction = RateCorrection(rawFps, format, from)
            if (afrTrackSwitchInFlight) rateCorrection.value = correction else correctRate(correction, follows = false)
            return
        }
        if (from == RateFrom.TRACKS) {
            knownRate = null
            headerRateRaw = known.raw
            if (knownFrom == KnownFrom.LAST_EPISODE) countLastEpisodeRate(right = true)
        }
    }
    if (from == RateFrom.TRACKS) checkHeaderRate(rawFps, format)
}

/** Asks the TV again, from the film's own rate. False when nothing holds the film for it. */
internal fun PlayerRuntimeController.correctRate(correction: RateCorrection, follows: Boolean = true): Boolean {
    if (_exoPlayer == null || isReleasingPlayer) return false
    trackAfrAttemptedForCurrentStream = false
    maybeRunTrackFormatAfr(correction.rawFps, correction.format, correction.from, follows = follows)
    return afrTrackSwitchInFlight
}

/** The wait for the TV, cut short when the film turns out to need another rate: that one waits in full. */
internal suspend fun PlayerRuntimeController.settleOrCorrect(userDelayMs: Long) = coroutineScope {
    val settle = launch {
        AfrSettle.awaitSettled(context, FrameRateUtils.lastSwitchRequestedAtElapsed, userDelayMs)
    }
    val correction = launch {
        rateCorrection.filterNotNull().first()
        settle.cancel()
    }
    settle.join()
    correction.cancel()
}

/** The tracks are out: they carry what the header could not, so the saved rate is written again from them. */
private fun PlayerRuntimeController.checkHeaderRate(rawFps: Float, format: Format) {
    val header = headerRateRaw
    if (header <= 0f || rawFps < 20f) return
    headerRateRaw = 0f
    val snapped = FrameRateUtils.snapToStandardRate(rawFps)
    val agreed = FrameRateUtils.snapToStandardRate(header) == snapped
    noteEarlyRate("AFR_EARLY: tracks fps=$rawFps agreed=$agreed")
    FrameRateUtils.cacheFrameRate(
        currentStreamUrl,
        currentHeaders,
        FrameRateUtils.FrameRateDetection(
            raw = rawFps,
            snapped = snapped,
            videoWidth = format.width.takeIf { it > 0 },
            videoHeight = format.height.takeIf { it > 0 },
            interlaced = VideoInterlace.isInterlaced(format),
            dynamicRange = filmDynamicRange(format)
        ),
        currentFilename
    )
}

internal fun PlayerRuntimeController.noteEarlyRate(line: String) {
    Log.i(PlayerRuntimeController.TAG, line)
    playbackAnalyticsDiagnostics.recordRawEventLine(line)
}

internal fun PlayerRuntimeController.resetHeaderRate() {
    headerRateRaw = 0f
    knownRate = null
    rateKeptForNextEpisode = false
    rateCorrection.value = null
    switchedEarly = false
    firstPictureAtMs = 0L
    hdrPictureHoldJob?.cancel()
    hdrPictureHoldJob = null
    hdrPictureHolding = false
}

/** True while the film has to stand on its first picture; it then starts by itself, unless the viewer paused. */
internal fun PlayerRuntimeController.holdFilmForHdrPicture(player: ExoPlayer): Boolean {
    if (hdrPictureHolding) return true
    if (!switchedEarly) return false
    val leftMs = FilmHeaderRate.hdrHoldLeftMs(
        holdMs = FilmHeaderRate.hdrHoldMs(am9SystemProperty(FilmHeaderRate.HDR_HOLD_PROPERTY)),
        switchedEarly = switchedEarly,
        range = player.videoFormat?.let(::filmDynamicRange) ?: FilmDynamicRange.UNKNOWN,
        firstPictureAtMs = firstPictureAtMs,
        nowMs = SystemClock.elapsedRealtime()
    )
    // Once per film: a later start is a rebuffer or the viewer's own play.
    switchedEarly = false
    if (leftMs <= 0L) return false
    hdrPictureHolding = true
    hdrPictureHoldJob = scope.launch {
        StartSteps.begin("hdr_hold")
        try {
            delay(leftMs)
        } finally {
            StartSteps.end("hdr_hold")
        }
        hdrPictureHolding = false
        if (_exoPlayer !== player || isReleasingPlayer || userPausedManually) return@launch
        if (afrTrackSwitchInFlight || afrSettleHolding) return@launch
        player.playWhenReady = true
        player.play()
    }
    return true
}
