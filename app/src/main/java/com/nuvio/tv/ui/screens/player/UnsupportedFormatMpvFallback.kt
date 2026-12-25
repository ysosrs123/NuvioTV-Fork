package com.nuvio.tv.ui.screens.player

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.upstream.Loader
import com.nuvio.tv.core.player.DecodeOrderTimestamps
import com.nuvio.tv.core.player.SoftwareDecodeSpeed
import com.nuvio.tv.data.local.InternalPlayerEngine

/**
 * Formats ExoPlayer cannot show at all (DivX 3, WMV / ASF, RealVideo, a VC-1 or AV1 decoder that will not start) go to
 * MPV, whose software decoders cover them, instead of ending on an error screen or playing sound without picture.
 * One switch per stream. Formats ExoPlayer can play never take this route.
 */
internal object UnsupportedFormatMpvFallbackPolicy {

    fun shouldSwitchForUnplayableVideoTrack(
        exoPlayerActive: Boolean,
        alreadySwitched: Boolean,
        videoTrackPresent: Boolean,
        videoTrackSelected: Boolean,
        videoFormatSupport: Int
    ): Boolean {
        if (!exoPlayerActive || alreadySwitched) return false
        if (!videoTrackPresent || videoTrackSelected) return false
        return videoFormatSupport == C.FORMAT_UNSUPPORTED_SUBTYPE ||
            videoFormatSupport == C.FORMAT_UNSUPPORTED_TYPE
    }

    fun shouldSwitchForFatalError(
        exoPlayerActive: Boolean,
        alreadySwitched: Boolean,
        hasRenderedFirstFrame: Boolean,
        errorCode: Int,
        videoMimeType: String?,
        fileName: String?,
        streamMimeType: String?,
        videoCodecs: String? = null,
        isLocalFile: Boolean = false
    ): Boolean {
        if (!exoPlayerActive || alreadySwitched) return false
        return when (errorCode) {
            // Dead links and web pages end here too, so the name or type must say it is such a file. A Blu-ray name
            // alone is trusted only for a local file; a link is checked by its first bytes in the probe.
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ->
                !hasRenderedFirstFrame &&
                    (isMpvOnlyContainer(fileName, streamMimeType) || (isLocalFile && hasBlurayTransportStreamName(fileName)))
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ->
                isLegacyVideoMime(videoMimeType) || needsSoftwareDecode(videoMimeType, videoCodecs) ||
                    (!hasRenderedFirstFrame && videoMimeType?.lowercase() == MimeTypes.VIDEO_AV1)
            else -> false
        }
    }

    /**
     * H.264 High 10 (Hi10P), High 4:2:2 and High 4:4:4. TV chips decode none of them in hardware, so when the box says
     * so before playing, the stream goes to MPV's software decoder at once instead of failing through the retries.
     */
    fun shouldSwitchForHighBitDepthH264(
        exoPlayerActive: Boolean,
        alreadySwitched: Boolean,
        videoMimeType: String?,
        videoCodecs: String?,
        videoFormatSupport: Int
    ): Boolean {
        if (!exoPlayerActive || alreadySwitched) return false
        return isHighBitDepthH264(videoMimeType, videoCodecs) && videoFormatSupport != C.FORMAT_HANDLED
    }

    private val AVC_PROFILE = Regex("avc[13]\\.([0-9a-f]{2})")
    private val HIGH_BIT_DEPTH_PROFILES = setOf(110, 122, 244)

    fun isHighBitDepthH264(mimeType: String?, codecs: String?): Boolean {
        if (mimeType?.lowercase() != MimeTypes.VIDEO_H264) return false
        val profile = codecs?.lowercase()?.let { AVC_PROFILE.find(it) }?.groupValues?.get(1)?.toIntOrNull(16) ?: return false
        return profile in HIGH_BIT_DEPTH_PROFILES
    }

    /**
     * HEVC Range Extensions (profile 4: 4:2:2 and 4:4:4). Few TV chips decode it, so a box that says no before playing
     * goes to MPV's software decoder at once, as Hi10P does, when the box is quick enough for that.
     */
    fun shouldSwitchForRangeExtensionsHevc(
        exoPlayerActive: Boolean,
        alreadySwitched: Boolean,
        videoMimeType: String?,
        videoCodecs: String?,
        videoFormatSupport: Int,
        boxKeepsUp: Boolean
    ): Boolean {
        if (!exoPlayerActive || alreadySwitched || !boxKeepsUp) return false
        return isRangeExtensionsHevc(videoMimeType, videoCodecs) && videoFormatSupport != C.FORMAT_HANDLED
    }

    /**
     * Range Extensions on a box too slow for software decoding: MPV would play it in slow motion, so it stays off
     * every route to MPV and the box card says why.
     */
    fun tooHeavyForSoftware(videoMimeType: String?, videoCodecs: String?, boxKeepsUp: Boolean): Boolean =
        !boxKeepsUp && isRangeExtensionsHevc(videoMimeType, videoCodecs)

    /**
     * Some chips take a Range Extensions file, then never show a frame. With the decoder open, plenty buffered and still
     * no picture at the first check, the start does not wait out its ceiling: MPV's software decoder takes over, or on a
     * box too slow for that the box card shows.
     */
    fun shouldSwitchForSilentRangeExtensionsDecoder(
        exoPlayerActive: Boolean,
        alreadySwitched: Boolean,
        inBackground: Boolean,
        videoMimeType: String?,
        videoCodecs: String?,
        decoderOpened: Boolean,
        ready: Boolean,
        bufferedAheadMs: Long
    ): Boolean {
        if (!exoPlayerActive || alreadySwitched || inBackground) return false
        return isRangeExtensionsHevc(videoMimeType, videoCodecs) && decoderOpened && !ready &&
            bufferedAheadMs >= StartupWatchdogDecision.WELL_AHEAD_MS
    }

    private val HEVC_PROFILE = Regex("(?:hvc1|hev1)\\.[abc]?([0-9]+)")

    fun isRangeExtensionsHevc(mimeType: String?, codecs: String?): Boolean {
        if (mimeType?.lowercase() != MimeTypes.VIDEO_H265) return false
        return codecs?.lowercase()?.let { HEVC_PROFILE.find(it) }?.groupValues?.get(1) == "4"
    }

    /** Formats TV chips have no decoder for, so MPV plays them with its software decoder from the start. */
    fun needsSoftwareDecode(mimeType: String?, codecs: String?): Boolean =
        isHighBitDepthH264(mimeType, codecs) || isRangeExtensionsHevc(mimeType, codecs)

    /**
     * The error screen's "Switch to MPV player" for a decoder failure. Not when this link already went to MPV's
     * software decoder and came back: the button would only run that same attempt again.
     */
    fun offerMpvSwitchOnError(
        clearKeysNeedExoPlayer: Boolean,
        mpvActive: Boolean,
        decoderError: Boolean,
        softwareDecodeTried: Boolean,
        tooHeavyForSoftware: Boolean = false
    ): Boolean = !clearKeysNeedExoPlayer && !mpvActive && decoderError && !softwareDecodeTried && !tooHeavyForSoftware

    enum class LoaderCrashStep { NONE, RETRY_SAME_ENGINE, SWITCH_TO_MPV }

    /**
     * ExoPlayer's reader crashed on the file's own bytes: an unchecked exception thrown by a Media3 extractor inside
     * a progressive load, not a network or memory failure and not Arc's own load path. One rebuild rules out a
     * passing fault; the same bytes crashing it again send the file to MPV's reader.
     */
    fun loaderCrashStep(
        exoPlayerActive: Boolean,
        alreadyRetried: Boolean,
        alreadySwitched: Boolean,
        error: Throwable?,
        streamMimeType: String?,
        isLive: Boolean
    ): LoaderCrashStep {
        if (!exoPlayerActive || isLive) return LoaderCrashStep.NONE
        val mime = streamMimeType?.lowercase()?.substringBefore(';')?.trim()
        if (mime != null && mime in SEGMENTED_STREAM_MIMES) return LoaderCrashStep.NONE
        val crash = loaderCrashCause(error) ?: return LoaderCrashStep.NONE
        if (!thrownByProgressiveReader(crash)) return LoaderCrashStep.NONE
        return when {
            !alreadyRetried -> LoaderCrashStep.RETRY_SAME_ENGINE
            !alreadySwitched -> LoaderCrashStep.SWITCH_TO_MPV
            else -> LoaderCrashStep.NONE
        }
    }

    fun loaderCrashCause(error: Throwable?): RuntimeException? {
        var current = error
        var crash: RuntimeException? = null
        repeat(MAX_CAUSE_DEPTH) {
            val throwable = current ?: return crash
            if (throwable is OutOfMemoryError || throwable is InterruptedException ||
                throwable is java.util.concurrent.CancellationException
            ) {
                return null
            }
            if (crash == null && throwable is Loader.UnexpectedLoaderException) {
                crash = throwable.cause as? RuntimeException ?: return null
            }
            current = throwable.cause.takeIf { it !== throwable }
        }
        return crash
    }

    /**
     * The first frame outside the runtime belongs to a Media3 extractor, and the load is a progressive one. A crash
     * thrown first in Arc's own sources or wrappers, or in a segmented stream's chunk, is not a reader fault.
     */
    fun thrownByProgressiveReader(crash: Throwable): Boolean {
        val frames = crash.stackTrace
        val first = frames.firstOrNull { frame -> RUNTIME_PREFIXES.none { frame.className.startsWith(it) } }
            ?: return false
        if (READER_PREFIXES.none { first.className.startsWith(it) }) return false
        if (frames.any { frame -> SEGMENTED_LOADER_PREFIXES.any { frame.className.startsWith(it) } }) return false
        return frames.any { it.className.startsWith(PROGRESSIVE_PERIOD) }
    }

    /**
     * One report line for any crash inside a load, with its class and the frames it was thrown at, written as
     * class#method(line) with # for the dots so the report's host rule leaves them alone. Whole frames are left off
     * the end to stay inside the recorder's cut.
     */
    fun loaderCrashLine(error: Throwable?, step: LoaderCrashStep, maxChars: Int = LOADER_CRASH_LINE_CHARS): String? {
        val crash = loaderCrashCause(error) ?: return null
        val origin = if (thrownByProgressiveReader(crash)) "media3" else "other"
        var line = "reader_crash origin=$origin step=${step.name.lowercase()} " +
            "cause=${crash.javaClass.name.replace('.', '#')} at="
        var frames = 0
        for (frame in crash.stackTrace.take(MAX_CRASH_FRAMES)) {
            val text = "${frame.className.replace('.', '#')}#${frame.methodName}(${frame.lineNumber})"
            val next = if (frames == 0) line + text else "$line < $text"
            if (next.length > maxChars) break
            line = next
            frames++
        }
        if (frames == 0) line += "unknown"
        return line.take(maxChars)
    }

    /** A transport stream read with sound but no picture: VC-1 there has no reader in ExoPlayer. */
    fun shouldSwitchForMissingVideoTrack(
        exoPlayerActive: Boolean,
        alreadySwitched: Boolean,
        hasAudioTrack: Boolean,
        fileName: String?,
        streamMimeType: String?
    ): Boolean {
        if (!exoPlayerActive || alreadySwitched || !hasAudioTrack) return false
        if (streamMimeType?.lowercase()?.startsWith(MimeTypes.VIDEO_MP2T) == true) return true
        val name = fileName?.substringBefore('?')?.substringBefore('#')?.lowercase() ?: return false
        return TRANSPORT_STREAM_EXTENSIONS.any { name.endsWith(it) }
    }

    /** Containers ExoPlayer has no reader for and MPV has: WMV / ASF, RealMedia, OGM. */
    fun isMpvOnlyContainer(fileName: String?, streamMimeType: String?): Boolean {
        val mime = streamMimeType?.lowercase().orEmpty()
        if (MPV_ONLY_CONTAINER_MIMES.any { mime.startsWith(it) }) return true
        val name = fileName?.substringBefore('?')?.substringBefore('#')?.lowercase() ?: return false
        return MPV_ONLY_CONTAINER_EXTENSIONS.any { name.endsWith(it) }
    }

    /** Blu-ray / AVCHD transport streams (.m2ts, .mts), whose 192-byte packets ExoPlayer cannot follow. */
    fun hasBlurayTransportStreamName(fileName: String?): Boolean {
        val name = cleanName(fileName) ?: return false
        return BLURAY_TRANSPORT_STREAM_EXTENSIONS.any { name.endsWith(it) }
    }

    /**
     * Whether a link ExoPlayer refused is worth checking for the Blu-ray layout: its name says .m2ts / .mts, or it
     * has no name that already says what it is. Links named or typed as another container, a web page or an archive
     * go straight on to the dead-link handling.
     */
    fun shouldCheckForBlurayTransportStream(fileName: String?, streamMimeType: String?): Boolean {
        val mime = streamMimeType?.lowercase()?.substringBefore(';')?.trim().orEmpty()
        if (mime.isNotEmpty() && mime != MimeTypes.VIDEO_MP2T && mime != MIME_OCTET_STREAM) return false
        val name = cleanName(fileName) ?: return true
        if (hasBlurayTransportStreamName(name)) return true
        val lastSegment = name.substringAfterLast('/')
        return NAMED_OTHER_EXTENSIONS.none { lastSegment.endsWith(it) }
    }

    private fun cleanName(fileName: String?): String? =
        fileName?.substringBefore('?')?.substringBefore('#')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

    /** A transport stream with a 4-byte timestamp before each 188-byte packet, as on Blu-ray discs and AVCHD cameras. */
    fun isBlurayTransportStream(head: ByteArray): Boolean {
        if (head.size < BDAV_PACKET_SIZE * (BDAV_SNIFF_PACKETS - 1) + BDAV_SYNC_OFFSET + 1) return false
        return (0 until BDAV_SNIFF_PACKETS).all { head[BDAV_SYNC_OFFSET + it * BDAV_PACKET_SIZE] == TS_SYNC_BYTE }
    }

    const val BDAV_SNIFF_BYTES = 1024
    private const val BDAV_PACKET_SIZE = 192
    private const val BDAV_SYNC_OFFSET = 4
    private const val BDAV_SNIFF_PACKETS = 5
    private const val TS_SYNC_BYTE = 0x47.toByte()

    private const val MAX_CAUSE_DEPTH = 8
    private const val MAX_CRASH_FRAMES = 6
    const val LOADER_CRASH_LINE_CHARS = 240
    private val RUNTIME_PREFIXES = listOf("java.", "javax.", "kotlin.", "android.", "dalvik.", "libcore.", "sun.", "jdk.")
    private val READER_PREFIXES = listOf("androidx.media3.extractor.", "androidx.media3.container.")
    private val SEGMENTED_LOADER_PREFIXES = listOf(
        "androidx.media3.exoplayer.hls.", "androidx.media3.exoplayer.dash.",
        "androidx.media3.exoplayer.smoothstreaming.", "androidx.media3.exoplayer.rtsp."
    )
    private const val PROGRESSIVE_PERIOD = "androidx.media3.exoplayer.source.ProgressiveMediaPeriod"
    private val SEGMENTED_STREAM_MIMES = listOf(
        MimeTypes.APPLICATION_M3U8, MimeTypes.APPLICATION_MPD, MimeTypes.APPLICATION_SS, MimeTypes.APPLICATION_RTSP
    ).map { it.lowercase() }.toSet()
    private val TRANSPORT_STREAM_EXTENSIONS = listOf(".ts", ".m2ts", ".mts", ".m2t")
    private val MPV_ONLY_CONTAINER_EXTENSIONS = listOf(".wmv", ".asf", ".rm", ".rmvb", ".ogm")
    private val BLURAY_TRANSPORT_STREAM_EXTENSIONS = listOf(".m2ts", ".mts")
    private val NAMED_OTHER_EXTENSIONS = listOf(
        ".mkv", ".mk3d", ".mp4", ".m4v", ".mov", ".webm", ".avi", ".ts", ".m2t", ".mpg", ".mpeg", ".vob", ".flv",
        ".wmv", ".asf", ".rm", ".rmvb", ".ogm", ".ogv", ".m3u8", ".m3u", ".mpd", ".iso", ".rar", ".zip", ".7z",
        ".torrent", ".html", ".htm", ".json", ".txt", ".nfo", ".srt", ".jpg", ".png"
    )
    private const val MIME_OCTET_STREAM = "application/octet-stream"
    private val MPV_ONLY_CONTAINER_MIMES = listOf(
        "video/x-ms-wmv", "video/x-ms-asf", "application/vnd.ms-asf", "application/vnd.rn-realmedia",
        "video/vnd.rn-realvideo"
    )

    fun isLegacyVideoMime(mimeType: String?): Boolean =
        DecodeOrderTimestamps.maxReorderFramesFor(mimeType, null) != null ||
            Vc1VideoFormatHeuristics.isLikelyVc1(sampleMimeType = mimeType)
}

/** Switches the current stream to MPV. Returns false when the stream already took this route once. */
internal fun PlayerRuntimeController.switchToMpvForUnsupportedFormat(reason: String): Boolean {
    val url = currentStreamUrl
    val formatCheck = com.nuvio.tv.core.formatcheck.FormatCheckSession
    if (formatCheck.active && formatCheck.mpvFallbackBlocked) {
        Log.w(PlayerRuntimeController.TAG, "FORMAT_FALLBACK: format check on a 1 GB box, not switching to MPV ($reason)")
        formatCheck.onMpvFallbackBlocked()
        return false
    }
    if (url.isBlank() || clearKeysNeedExoPlayer) return false
    if (UnsupportedFormatMpvFallbackPolicy.tooHeavyForSoftware(
            currentVideoTrackMimeType, currentVideoTrackCodecs, SoftwareDecodeSpeed.boxKeepsUp
        )
    ) {
        Log.w(PlayerRuntimeController.TAG, "FORMAT_FALLBACK: no MPV for Range Extensions ($reason), box too slow for software decoding")
        return false
    }
    if (!mpvFormatFallbackStreamUrls.add(url)) return false
    if (UnsupportedFormatMpvFallbackPolicy.needsSoftwareDecode(currentVideoTrackMimeType, currentVideoTrackCodecs)) {
        mpvSoftwareDecodeStreamUrls.add(url)
        mpvSoftwareDecodeFormat = Format.Builder()
            .setSampleMimeType(currentVideoTrackMimeType)
            .setCodecs(currentVideoTrackCodecs)
            .setWidth(currentVideoTrackWidth)
            .setHeight(currentVideoTrackHeight)
            .build()
    }
    Log.w(
        PlayerRuntimeController.TAG,
        "FORMAT_FALLBACK: ExoPlayer cannot play this stream ($reason), mime=$currentVideoTrackMimeType; switching to MPV"
    )
    RecoveryStepNote.record(RecoveryStepNote.TO_MPV, reason)
    com.nuvio.tv.core.formatcheck.FormatCheckSession.onMovedToMpv()
    switchToInternalPlayerEngine(InternalPlayerEngine.MVP_PLAYER, reason = "unsupported-format:$reason")
    return true
}

internal val PlayerRuntimeController.isExoPlayerActiveForFormatFallback: Boolean
    get() = currentInternalPlayerEngine == InternalPlayerEngine.EXOPLAYER
