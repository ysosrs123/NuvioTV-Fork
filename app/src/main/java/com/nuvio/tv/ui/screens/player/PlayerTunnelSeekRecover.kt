package com.nuvio.tv.ui.screens.player

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun PlayerRuntimeController.onSeekForTunnelSeekRecover() {
    tunnelSeekRecoverJob?.cancel()
    tunnelSeekRecoverJob = null
    tunnelSeekPictureSeen = false
    if (isUsingMpvEngine()) return
    val player = _exoPlayer ?: return
    if (!player.isTunnelingEnabled || !isTunnelingActiveForCurrentPlayback || nativeVideoSelection.isSelected) return
    if (!currentStreamHasVideoTrack || !tunnelFramesReported || partyBridge?.inParty == true) return
    if (!PlayerTunnelSeekRecoverPolicy.enabled(tunnelSeekRecoverProperty())) return
    val renderedAtSeek = renderedFrameCount(player)

    tunnelSeekRecoverJob = scope.launch {
        var state = PlayerTunnelSeekRecoverPolicy.State()
        while (isActive) {
            delay(PlayerTunnelSeekRecoverPolicy.CHECK_MS)
            if (_exoPlayer !== player || isReleasingPlayer) return@launch
            val step = PlayerTunnelSeekRecoverPolicy.step(
                state,
                PlayerTunnelSeekRecoverPolicy.Sample(
                    tunneled = player.isTunnelingEnabled && isTunnelingActiveForCurrentPlayback,
                    hasVideo = currentStreamHasVideoTrack,
                    framesReportedBefore = tunnelFramesReported,
                    pictureSinceSeek = pictureSinceSeek(player, renderedAtSeek),
                    ready = player.playbackState == Player.STATE_READY,
                    playWhenReady = player.playWhenReady,
                    userPaused = userPausedManually,
                    positionMs = player.currentPosition,
                ),
            )
            state = step.state
            when (step.decision) {
                PlayerTunnelSeekRecoverPolicy.Decision.Continue -> Unit
                PlayerTunnelSeekRecoverPolicy.Decision.Stop -> return@launch
                PlayerTunnelSeekRecoverPolicy.Decision.Recover -> {
                    restartTunnelledVideo(player, state, renderedAtSeek)
                    return@launch
                }
            }
        }
    }
}

private suspend fun PlayerRuntimeController.restartTunnelledVideo(
    player: ExoPlayer,
    state: PlayerTunnelSeekRecoverPolicy.State,
    renderedAtSeek: Int?,
) {
    val positionMs = player.currentPosition
    Log.w(
        PlayerRuntimeController.TAG,
        "TUNNEL_SEEK_RECOVER: no picture ${state.readyPlayingMs}ms after a seek while the clock moved " +
            "${state.advancedMs}ms, pause and play at ${positionMs}ms"
    )
    queuePlaybackRawEventLine(
        "tunnel_seek_recover positionMs=$positionMs readyMs=${state.readyPlayingMs} advancedMs=${state.advancedMs}"
    )
    val resumed = withContext(NonCancellable) {
        player.pause()
        delay(PlayerTunnelSeekRecoverPolicy.PAUSE_MS)
        if (_exoPlayer !== player || isReleasingPlayer || userPausedManually || player.playWhenReady) {
            false
        } else {
            player.play()
            true
        }
    }
    if (!resumed) {
        queuePlaybackRawEventLine("tunnel_seek_recover_result picture=skipped")
        return
    }
    val resumedAtMs = SystemClock.elapsedRealtime()
    while (SystemClock.elapsedRealtime() - resumedAtMs < PlayerTunnelSeekRecoverPolicy.RESULT_WAIT_MS) {
        delay(PlayerTunnelSeekRecoverPolicy.CHECK_MS)
        if (_exoPlayer !== player || isReleasingPlayer) return
        if (pictureSinceSeek(player, renderedAtSeek)) {
            val ms = SystemClock.elapsedRealtime() - resumedAtMs
            Log.i(PlayerRuntimeController.TAG, "TUNNEL_SEEK_RECOVER: picture back ${ms}ms after play")
            queuePlaybackRawEventLine("tunnel_seek_recover_result picture=yes ms=$ms")
            return
        }
    }
    Log.w(PlayerRuntimeController.TAG, "TUNNEL_SEEK_RECOVER: still no picture after pause and play")
    queuePlaybackRawEventLine("tunnel_seek_recover_result picture=no")
}

private fun PlayerRuntimeController.pictureSinceSeek(player: ExoPlayer, renderedAtSeek: Int?): Boolean {
    if (tunnelSeekPictureSeen) return true
    val rendered = renderedFrameCount(player) ?: return false
    return renderedAtSeek != null && rendered > renderedAtSeek
}

private fun renderedFrameCount(player: ExoPlayer): Int? =
    player.videoDecoderCounters?.let {
        it.ensureUpdated()
        it.renderedOutputBufferCount
    }

private fun tunnelSeekRecoverProperty(): String? = runCatching {
    Class.forName("android.os.SystemProperties")
        .getMethod("get", String::class.java)
        .invoke(null, PlayerTunnelSeekRecoverPolicy.PROPERTY) as? String
}.getOrNull()

internal fun PlayerRuntimeController.resetTunnelSeekRecover() {
    tunnelSeekRecoverJob?.cancel()
    tunnelSeekRecoverJob = null
    tunnelSeekPictureSeen = false
    tunnelFramesReported = false
}
