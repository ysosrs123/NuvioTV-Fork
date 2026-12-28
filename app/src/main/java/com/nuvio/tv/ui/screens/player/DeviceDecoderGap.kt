@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Tracks
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import androidx.media3.exoplayer.ExoPlaybackException

/**
 * With "Device decoders only" a film whose sound neither the box decodes nor the output takes would play without any.
 * Arc's own decoder then steps in for that one film; the setting stays as it is.
 */
internal object DeviceDecoderGap {
    /** [mimes]: the film's sound tracks. True when none of them can play as it is and Arc can decode one. */
    fun leavesFilmSilent(
        decoderPriority: Int,
        pcmTried: Boolean,
        mimes: List<String?>,
        anyPlayable: Boolean,
        arcDecodes: (String) -> Boolean
    ): Boolean = decoderPriority == 0 && !pcmTried && !anyPlayable && mimes.any { it != null && arcDecodes(it) }

    /** A track the viewer picked that failed to open for want of a decoder. */
    fun lacksDecoder(
        errorCode: Int,
        decoderPriority: Int,
        pcmTried: Boolean,
        mime: String?,
        arcDecodes: (String) -> Boolean
    ): Boolean = errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED && decoderPriority == 0 && !pcmTried &&
        mime != null && MimeTypes.isAudio(mime) && arcDecodes(mime)
}

private fun arcDecodes(mime: String): Boolean = FfmpegLibrary.isAvailable() && FfmpegLibrary.supportsFormat(mime)

/** True when the film is being rebuilt with Arc's decoder, so the tracks of this build no longer matter. */
internal fun PlayerRuntimeController.decodeFilmThatWouldBeSilent(tracks: Tracks): Boolean {
    if (isUsingMpvEngine() || isAudioDisabledForCurrentPlayback) return false
    val groups = tracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
    if (groups.isEmpty()) return false
    val silent = DeviceDecoderGap.leavesFilmSilent(
        decoderPriority = cachedDecoderPriority,
        pcmTried = hasTriedAudioPcmFallback,
        mimes = groups.flatMap { group -> (0 until group.length).map { group.getTrackFormat(it).sampleMimeType } },
        anyPlayable = groups.any { it.isSupported(/* allowExceedsCapabilities= */ true) },
        arcDecodes = ::arcDecodes
    )
    if (silent) decodeWithArc("tracks", _exoPlayer?.currentPosition ?: 0L)
    return silent
}

internal fun PlayerRuntimeController.decodeTrackWithoutDecoder(error: PlaybackException, positionMs: Long): Boolean {
    val mime = (error as? ExoPlaybackException)?.rendererFormat?.sampleMimeType
    if (!DeviceDecoderGap.lacksDecoder(error.errorCode, cachedDecoderPriority, hasTriedAudioPcmFallback, mime, ::arcDecodes)) {
        return false
    }
    decodeWithArc("picked track", positionMs)
    return true
}

private fun PlayerRuntimeController.decodeWithArc(why: String, positionMs: Long) {
    val line = "AUDIO_DEVICE_ONLY_GAP: no decoder or output for this film's sound ($why), Arc decodes it"
    Log.i(PlayerRuntimeController.TAG, line)
    queuePlaybackRawEventLine(line)
    markAudioPcmFallbackTried(AudioInitPcmRule.Reason.NO_DEVICE_DECODER)
    retryCurrentStreamWithSafeAudioFallback(positionMs)
}
