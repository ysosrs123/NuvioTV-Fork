package com.nuvio.tv.ui.screens.player

import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.nuvio.tv.core.formatcheck.FormatCheckSession
import com.nuvio.tv.core.formatcheck.NoPictureFacts

internal fun PlayerRuntimeController.offerFormatCheckFacts() {
    if (FormatCheckSession.active) FormatCheckSession.setPlayerFacts { formatCheckNoPictureFacts() }
}

@OptIn(UnstableApi::class)
private fun PlayerRuntimeController.formatCheckNoPictureFacts(): NoPictureFacts? {
    val player = _exoPlayer ?: return null
    val counters = player.videoDecoderCounters?.also { it.ensureUpdated() }
    val format = player.videoFormat
    return NoPictureFacts(
        state = when (player.playbackState) {
            Player.STATE_IDLE -> "IDLE"
            Player.STATE_BUFFERING -> "BUFFERING"
            Player.STATE_READY -> "READY"
            Player.STATE_ENDED -> "ENDED"
            else -> "UNKNOWN"
        },
        playWhenReady = player.playWhenReady,
        loading = player.isLoading,
        bufferedMs = player.totalBufferedDuration,
        tunnelled = player.isTunnelingEnabled,
        hasAudio = player.audioFormat != null,
        decoder = FormatCheckSession.observation.value.decoder,
        mime = format?.sampleMimeType,
        codecs = format?.codecs,
        framesIn = counters?.queuedInputBufferCount ?: 0,
        framesShown = counters?.renderedOutputBufferCount ?: 0,
        framesSkipped = counters?.skippedOutputBufferCount ?: 0,
        framesDropped = counters?.droppedBufferCount ?: 0
    )
}
