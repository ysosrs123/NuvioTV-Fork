package com.nuvio.tv.ui.screens.player

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The screen rate mpv times frames to once frame rate matching has put the TV on a rate that fits the film.
 * mpv's Android output reports no refresh rate, so without one its display sync modes never start and each frame is
 * placed by the audio clock alone, landing on whichever refresh comes next. Where swaps really run at another rate
 * (Fire OS keeps apps on the old one), mpv measures that and uses the measured rate instead.
 */
internal data class MpvDisplayPacing(val displayFps: Double)

/** The rate frame rate matching put the screen on for one stream, kept across that stream's retries and engine switches. */
internal data class MpvAfrMemory(val streamUrl: String, val displayHz: Float, val filmFps: Float)

internal object MpvAfrPacing {
    /** `adb shell setprop debug.nuvio.mpv.afr_pacing 0` keeps mpv's audio clock timing after a frame rate switch. */
    const val PROPERTY = "debug.nuvio.mpv.afr_pacing"

    const val SYNC_AUDIO = "audio"
    const val SYNC_RESAMPLE = "display-resample"
    const val SYNC_DROP_REPEAT = "display-vdrop"

    private const val MAX_REFRESHES_PER_FRAME = 5
    private const val FIT_TOLERANCE = 0.005
    private const val SAME_RATE_HZ = 0.01f

    /** [displayHz] is the mode frame rate matching applied for this film, 0 when it applied none. */
    fun decide(displayHz: Float, filmFps: Float, property: String?): MpvDisplayPacing? {
        if (property?.trim() == "0") return null
        if (displayHz <= 0f || filmFps <= 0f) return null
        val ratio = displayHz.toDouble() / filmFps.toDouble()
        val refreshes = ratio.roundToInt()
        if (refreshes !in 1..MAX_REFRESHES_PER_FRAME) return null
        if (abs(ratio - refreshes) / refreshes > FIT_TOLERANCE) return null
        return MpvDisplayPacing(displayHz.toDouble())
    }

    /**
     * A retry or an engine switch starts the same stream again, and its frame rate probe can come back empty or late.
     * While the screen is still on the rate matched for that stream, the pacing carries over.
     */
    fun decideForStart(
        displayHz: Float,
        filmFps: Float,
        property: String?,
        memory: MpvAfrMemory?,
        streamUrl: String,
        screenHz: Float
    ): MpvDisplayPacing? {
        decide(displayHz, filmFps, property)?.let { return it }
        val kept = memory?.takeIf { streamUrl.isNotBlank() && it.streamUrl == streamUrl } ?: return null
        if (screenHz <= 0f || abs(screenHz - kept.displayHz) > SAME_RATE_HZ) return null
        return decide(kept.displayHz, kept.filmFps, property)
    }

    /** Passthrough sound cannot be resampled, and mpv then leaves display-resample for its audio timing. */
    fun videoSync(pacing: MpvDisplayPacing?, audioOutFormat: String?): String = when {
        pacing == null -> SYNC_AUDIO
        audioOutFormat?.startsWith("spdif") == true -> SYNC_DROP_REPEAT
        else -> SYNC_RESAMPLE
    }

    fun displayFpsOverride(pacing: MpvDisplayPacing?): String =
        pacing?.let { String.format(Locale.US, "%.6f", it.displayFps) } ?: "0"

    fun systemProperty(): String? = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, PROPERTY) as? String
    }.getOrNull()
}

/** mpv's own frame timing figures for a report; null where mpv does not give one in its current mode. */
internal data class MpvFrameTiming(
    val videoSync: String?,
    val displayFps: Double?,
    val estimatedDisplayFps: Double?,
    val estimatedVfFps: Double?,
    val containerFps: Double?,
    val vsyncJitter: Double?,
    val vsyncRatio: Double?,
    val mistimedFrames: Long?,
    val delayedFrames: Long?,
    val droppedFrames: Long?
) {
    fun line(): String = buildString {
        append("sync=").append(videoSync ?: "-")
        append(" display=").append(fps(displayFps))
        append(" measured=").append(fps(estimatedDisplayFps))
        append(" film=").append(fps(estimatedVfFps))
        append(" container=").append(fps(containerFps))
        append(" jitter=").append(vsyncJitter?.let { String.format(Locale.US, "%.4f", it) } ?: "-")
        append(" ratio=").append(vsyncRatio?.let { String.format(Locale.US, "%.3f", it) } ?: "-")
        append(" mistimed=").append(mistimedFrames ?: "-")
        append(" delayed=").append(delayedFrames ?: "-")
        append(" dropped=").append(droppedFrames ?: "-")
    }

    private fun fps(value: Double?): String =
        value?.takeIf { it > 0.0 }?.let { String.format(Locale.US, "%.3f", it) } ?: "-"
}

/**
 * When a timing line goes into the report: once after the first [FIRST_AFTER_MS] of play, again whenever mpv changes
 * its sync mode, and every [EVERY_MS] after that. Starts over for each stream.
 */
internal class MpvFrameTimingLog {
    private var key: Any? = null
    private var playingSinceMs = -1L
    private var lastLineAtMs = -1L
    private var lastSync: String? = null

    fun lineDue(streamKey: Any?, nowMs: Long, playing: Boolean, timing: MpvFrameTiming?): String? {
        if (streamKey != key) {
            key = streamKey
            playingSinceMs = -1L
            lastLineAtMs = -1L
            lastSync = null
        }
        if (!playing || timing == null) return null
        if (playingSinceMs < 0L) playingSinceMs = nowMs
        val due = when {
            lastLineAtMs < 0L -> nowMs - playingSinceMs >= FIRST_AFTER_MS
            timing.videoSync != lastSync -> true
            else -> nowMs - lastLineAtMs >= EVERY_MS
        }
        if (!due) return null
        lastLineAtMs = nowMs
        lastSync = timing.videoSync
        return timing.line()
    }

    companion object {
        const val FIRST_AFTER_MS = 15_000L
        const val EVERY_MS = 60_000L
    }
}
