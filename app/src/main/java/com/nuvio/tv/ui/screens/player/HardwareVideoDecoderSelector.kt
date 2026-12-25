package com.nuvio.tv.ui.screens.player

import android.media.MediaCodecList
import android.os.Build
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo

private val HARDWARE_FIRST_VIDEO_TYPES = setOf(
    MimeTypes.VIDEO_H264,
    MimeTypes.VIDEO_H265,
    MimeTypes.VIDEO_VP9,
    MimeTypes.VIDEO_AV1,
    MimeTypes.VIDEO_DOLBY_VISION,
)

private val SOFTWARE_DECODER_PREFIXES = listOf("omx.google.", "c2.android.", "c2.google.", "omx.ffmpeg.")
private const val MTK_CODEC2_DECODER_PREFIX = "c2.mtk."

/**
 * Android's software decoders are left out only when a hardware decoder supports this exact format
 * (profile, level, size), so a stream beyond the hardware still plays in software.
 */
internal fun <T> hardwareFirstVideoDecoders(
    mimeType: String?,
    decoders: List<T>,
    isSoftware: (T) -> Boolean,
    supportsFormat: (T) -> Boolean,
): List<T> {
    if (mimeType !in HARDWARE_FIRST_VIDEO_TYPES) return decoders
    val hardware = decoders.filterNot(isSoftware)
    return if (hardware.any(supportsFormat)) hardware else decoders
}

internal fun hardwareFirstVideoDecoders(format: Format, decoders: List<MediaCodecInfo>): List<MediaCodecInfo> =
    hardwareFirstVideoDecoders(format.sampleMimeType, decoders, ::isSoftwareDecoder) {
        runCatching { it.isFormatSupported(format) }.getOrDefault(false)
    }

private const val AMLOGIC_AVC_DECODER = "c2.amlogic.avc.decoder"
private const val FULL_HD_PIXELS = 1920 * 1088
private const val HIGHEST_ACCEPTED_FRAME_RATE = 30.5f

/**
 * Amlogic's H.264 decoder fails at configure when told a frame rate above 30 fps for a picture larger than
 * 1080p, and takes the same picture when no rate is given. The stream's own timestamps still pace the output.
 */
internal fun decoderRefusesDeclaredFrameRate(
    decoderName: String,
    mimeType: String?,
    width: Int,
    height: Int,
    frameRate: Float,
): Boolean =
    decoderName.equals(AMLOGIC_AVC_DECODER, ignoreCase = true) &&
        mimeType == MimeTypes.VIDEO_H264 &&
        width.toLong() * height > FULL_HD_PIXELS &&
        frameRate > HIGHEST_ACCEPTED_FRAME_RATE

/**
 * MediaTek Codec2 TV video decoders (`c2.mtk.*`) can stay off the hardware display/PQ pipeline if
 * initially configured on an off-display surface (placeholder or API 35+ detached surface) and
 * moved to the real `SurfaceView` later. Other decoders keep upstream Media3 surface behavior.
 */
internal fun requiresRealSurfaceForInitialCodec(codecName: String): Boolean =
    codecName.startsWith(MTK_CODEC2_DECODER_PREFIX, ignoreCase = true)

/** For reports: whether a decoder was opened on the picture itself or on Media3's stand-in for it. */
internal fun firstSurfaceLabel(surface: android.view.Surface?): String = when (surface) {
    null -> "none"
    is androidx.media3.exoplayer.video.PlaceholderSurface -> "placeholder"
    else -> "screen"
}

/**
 * Startup gate for [DecodeOrderPtsVideoRenderer], applied only to decoders matching
 * [requiresRealSurfaceForInitialCodec] (`c2.mtk.*`).
 *
 * Keeps new non-tunneled `c2.mtk.*` codec creation off Media3's placeholder and detached surfaces
 * until a real output surface is attached, and suppresses Media3's `getCodec() == null` readiness
 * shortcut only while [isAwaitingRealSurface] is true before a codec has been initialized since
 * the last renderer reset (or transition from tunneled to non-tunneled playback). Non-`c2.mtk.*`
 * decoders never engage this gate and pass straight through to upstream Media3.
 *
 * Once a codec exists, Media3's own `VideoFrameReleaseControl` gates readiness on first-frame
 * release (and resets across seeks, surface changes, and stream changes); parking an existing live
 * codec on its placeholder/detached surface across surface loss keeps upstream Media3 behavior,
 * and if Media3 releases the codec mid-session (e.g. flush-release on disable or background
 * reclamation), [hasInitializedCodec] stays true across re-enable (and [isAwaitingRealSurface]
 * stays false) so a paused player does not enter `STATE_BUFFERING`.
 *
 * If the gate blocks in the foreground without a surface for [surfaceWaitTimeoutMs], it drops for
 * this renderer until [onReset] (falling back to upstream Media3 placeholder/readiness behavior)
 * so a missing surface cannot leave playback stuck in `STATE_BUFFERING`. The timer pauses and
 * resets while backgrounded so leaving the app during startup does not initialize a codec on a
 * placeholder surface. `VIDEO_EFFECT` (`VideoSink`) is unaffected.
 */
internal class HardwareVideoStartupGate(
    private val surfaceWaitTimeoutMs: Long = DEFAULT_SURFACE_WAIT_TIMEOUT_MS,
    private val onSurfaceWaitTimeout: (waitedMs: Long) -> Unit = {},
) {
    companion object {
        const val DEFAULT_SURFACE_WAIT_TIMEOUT_MS = 2_000L
        private const val UNSET_MS = Long.MIN_VALUE
    }

    var hasInitializedCodec: Boolean = false
        private set

    var isAwaitingRealSurface: Boolean = false
        private set

    var timedOutWaitingForSurface: Boolean = false
        private set

    private var wasTunneled: Boolean = false
    private var foregroundWaitStartedAtMs: Long = UNSET_MS

    fun onEnabled(hasCodec: Boolean, tunneling: Boolean) {
        foregroundWaitStartedAtMs = UNSET_MS
        isAwaitingRealSurface = false
        if (hasCodec) {
            hasInitializedCodec = true
        } else if (wasTunneled && !tunneling) {
            // MediaCodecVideoRenderer.onEnabled() releases a retained tunneled codec when switching
            // to non-tunneled playback; re-arm the gate for the new non-tunneled codec.
            hasInitializedCodec = false
            timedOutWaitingForSurface = false
        }
        wasTunneled = tunneling
    }

    fun onCodecInitialized() {
        hasInitializedCodec = true
        isAwaitingRealSurface = false
        foregroundWaitStartedAtMs = UNSET_MS
    }

    fun onReset() {
        hasInitializedCodec = false
        isAwaitingRealSurface = false
        wasTunneled = false
        foregroundWaitStartedAtMs = UNSET_MS
        timedOutWaitingForSurface = false
    }

    fun shouldAllowOffDisplaySurface(
        hasCodec: Boolean,
        superAllowed: Boolean,
        tunneling: Boolean = false,
        nowMs: Long = 0L,
        isInBackground: Boolean = false,
    ): Boolean {
        if (!superAllowed) return false
        if (hasCodec || tunneling || timedOutWaitingForSurface) return true
        val timedOut = checkForegroundWaitTimeout(nowMs = nowMs, isInBackground = isInBackground)
        if (!timedOut && !hasInitializedCodec) {
            isAwaitingRealSurface = true
        }
        return timedOut
    }

    fun isReady(
        superReady: Boolean,
        tunneling: Boolean,
        hasCodec: Boolean,
        nowMs: Long = 0L,
        isInBackground: Boolean = false,
    ): Boolean {
        if (!superReady) return false
        if (!isAwaitingRealSurface || tunneling || hasCodec || hasInitializedCodec || timedOutWaitingForSurface) {
            return true
        }
        return checkForegroundWaitTimeout(nowMs = nowMs, isInBackground = isInBackground)
    }

    private fun checkForegroundWaitTimeout(nowMs: Long, isInBackground: Boolean): Boolean {
        if (isInBackground) {
            foregroundWaitStartedAtMs = UNSET_MS
            return false
        }
        if (foregroundWaitStartedAtMs == UNSET_MS) {
            foregroundWaitStartedAtMs = nowMs
            return false
        }
        val waitedMs = nowMs - foregroundWaitStartedAtMs
        if (waitedMs >= surfaceWaitTimeoutMs) {
            timedOutWaitingForSurface = true
            isAwaitingRealSurface = false
            onSurfaceWaitTimeout(waitedMs)
            return true
        }
        return false
    }
}

internal fun isSoftwareDecoder(info: MediaCodecInfo): Boolean =
    info.softwareOnly || hasSoftwareDecoderName(info.name)

internal fun hasSoftwareDecoderName(name: String): Boolean {
    val lower = name.lowercase()
    return SOFTWARE_DECODER_PREFIXES.any { lower.startsWith(it) }
}

/** Extension decoders (libdav1d, libgav1, ffmpeg) are always software. */
internal fun isSoftwareVideoDecoderName(name: String, softwareOnlyNames: Set<String>): Boolean {
    val lower = name.lowercase()
    return lower in softwareOnlyNames ||
        hasSoftwareDecoderName(lower) ||
        lower.startsWith("lib") ||
        lower.startsWith("ffmpeg")
}

internal val softwareOnlyDecoderNames: Set<String> by lazy {
    if (Build.VERSION.SDK_INT < 29) return@lazy emptySet()
    runCatching {
        MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
            .filter { !it.isEncoder && it.isSoftwareOnly }
            .map { it.name.lowercase() }
            .toSet()
    }.getOrDefault(emptySet())
}
