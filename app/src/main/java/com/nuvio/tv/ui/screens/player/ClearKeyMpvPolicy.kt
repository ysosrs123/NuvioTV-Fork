package com.nuvio.tv.ui.screens.player

import androidx.media3.common.MimeTypes
import com.nuvio.tv.data.local.InternalPlayerEngine
import java.util.Locale

internal object ClearKeyMpvPolicy {

    // FFmpeg decrypts ClearKey only in its DASH and MP4 demuxers; HLS, Matroska, TS and unknown types stay on ExoPlayer.
    private val mpvDecryptableMimeTypes = setOf(
        MimeTypes.APPLICATION_MPD,
        MimeTypes.VIDEO_MP4,
        MimeTypes.AUDIO_MP4,
        "video/quicktime"
    )

    fun mpvCanDecrypt(streamMimeType: String?): Boolean =
        streamMimeType?.substringBefore(';')?.trim()?.lowercase(Locale.US) in mpvDecryptableMimeTypes

    /** MPV can take this ClearKey stream: a type FFmpeg decrypts and at least one key it can be given. */
    fun mpvCanPlay(clearKeys: String, streamMimeType: String?): Boolean =
        mpvCanDecrypt(streamMimeType) && clearKeyLavfOptions(clearKeys).isNotEmpty()

    /** ExoPlayer first; MPV only when it was asked for by name (setting, switch or failover) and can decrypt. */
    fun startEngine(
        requested: InternalPlayerEngine,
        clearKeys: String?,
        streamMimeType: String?
    ): InternalPlayerEngine = when {
        clearKeys == null -> requested
        requested == InternalPlayerEngine.MVP_PLAYER && mpvCanPlay(clearKeys, streamMimeType) -> InternalPlayerEngine.MVP_PLAYER
        else -> InternalPlayerEngine.EXOPLAYER
    }
}
