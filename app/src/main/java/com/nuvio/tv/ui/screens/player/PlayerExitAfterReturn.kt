package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.player.PlayerExitFlush
import com.nuvio.tv.core.player.PlayerExitSlot
import com.nuvio.tv.core.player.PlayerTeardownOrder
import com.nuvio.tv.core.player.PlayerTeardownTiming
import com.nuvio.tv.core.player.TeardownStep

/** What the exit card records about the moment Back was pressed, read before playback stops. */
internal data class PlayerExitCapture(
    val atElapsedMs: Long,
    val atWallMs: Long,
    val audioPath: String?,
    val audioFromIec: Boolean,
    val prewarmCancelled: Boolean = false
) {
    companion object {
        fun now(controller: PlayerRuntimeController) = PlayerExitCapture(
            atElapsedMs = android.os.SystemClock.elapsedRealtime(),
            atWallMs = System.currentTimeMillis(),
            audioPath = controller.currentAudioPathDescription,
            audioFromIec = controller.currentAudioPathFromIec
        )
    }
}

/** What the exit's progress save reads instead of the player, which only answers on the screen thread. */
internal data class ExitPlaybackSnapshot(val positionMs: Long?, val durationMs: Long, val ended: Boolean) {
    companion object {
        fun read(player: androidx.media3.common.Player) = ExitPlaybackSnapshot(
            positionMs = player.currentPosition,
            durationMs = player.duration,
            ended = player.playbackState == androidx.media3.common.Player.STATE_ENDED
        )
    }
}

/**
 * Back with ExoPlayer: progress is saved and the stop sent with the position at Back, then playback stops (picture,
 * sound, and on the playback thread the decoder and the passthrough track start closing). Everything else of
 * [PlayerRuntimeController.stopAndRelease], ExoPlayer.release() included, is held in [PlayerExitSlot] until the
 * screen returned to has drawn. release() stays on the screen thread: the player was built there.
 *
 * The save and the stop run on their own thread from a snapshot of the position taken here, and the held release
 * waits for them. The media session is released on a message of its own before the rest.
 *
 * MPV is released at once: its surface and stuck-core handling are written for a core that is released before its
 * view goes. False means nothing was held and the caller releases in place.
 */
internal fun PlayerRuntimeController.leaveNowReleaseAfterReturn(): Boolean {
    if (exitState.pending) return true
    if (exitState.released || isUsingMpvEngine()) return false
    val player = _exoPlayer ?: return false
    if (!exitState.begin()) return false
    val now = PlayerTeardownTiming(PlayerTeardownTiming.SITE_EXIT)
    now.measure("prewarm") { PlayerPlaybackNetworking.cancelSelectedPlaybackPrewarm(currentStreamUrl, currentHeaders) }
    val capture = PlayerExitCapture.now(this).copy(prewarmCancelled = true)
    com.nuvio.tv.core.image.PictureMemoryRelease.cancelDuringFilm()
    isReleasingPlayer = true
    playbackRecoveryJob?.cancel()
    errorRetryJob?.cancel()
    exitPlaybackSnapshot = ExitPlaybackSnapshot.read(player)
    exitState.flushed()
    val flush = PlayerExitFlush()
    flush.start {
        try {
            flushPlaybackSnapshotNow(timing = null, offMain = true)
        } finally {
            exitPlaybackSnapshot = null
        }
    }
    progressJob?.cancel()
    stopWatchProgressSaving()
    seekProgressSyncJob?.cancel()
    now.mark("flush")
    // As in releasePlayer: the codec and the buffer are told before stop() that the screen is being left.
    currentVideoCodecClose?.leaving = true
    val trim = (_loadControl as? com.nuvio.tv.core.player.BufferBudgetControl)?.stopTrim
    trim?.holdForRelease()
    teardownTiming = now
    try {
        PlayerTeardownOrder.run(PlayerTeardownOrder.beforeRelease(leavingScreen = true), now) { step ->
            when (step) {
                TeardownStep.PAUSE -> { player.playWhenReady = false }
                TeardownStep.STOP -> { player.stop() }
                TeardownStep.DETACH_SURFACE -> {}
            }
        }
    } finally {
        teardownTiming = null
    }
    // With the target out of reach stop() freed nothing: the pool goes back now, on its own thread and in steps,
    // instead of staying held until the release while the screen returned to loads its pictures.
    trim?.trimInBackground()
    now.mark("trim")
    val calls = now.slowCalls()
    android.util.Log.i(PlayerRuntimeController.TAG, "PLAYER_EXIT_NOW: ${now.brief()}" + if (calls.isEmpty()) "" else " $calls")
    PlayerExitSlot.shared.hold(
        "player",
        PlayerExitSlot.FALLBACK_MS,
        early = { releaseMediaSession() }
    ) { by, heldMs ->
        val waitedAt = android.os.SystemClock.elapsedRealtime()
        val flushed = flush.await(PlayerExitFlush.WAIT_MS)
        android.util.Log.i(
            PlayerRuntimeController.TAG,
            "PLAYER_EXIT_FLUSH: done=$flushed flushMs=${flush.spentMs} " +
                "waitMs=${android.os.SystemClock.elapsedRealtime() - waitedAt}" +
                (flush.failure?.let { " failed=${it.javaClass.simpleName}" } ?: "")
        )
        flush.failure?.let { android.util.Log.w(PlayerRuntimeController.TAG, "Exit progress save failed", it) }
        val later = PlayerTeardownTiming(PlayerTeardownTiming.SITE_EXIT)
        later.releasedLater(now, heldMs, by)
        try {
            stopAndRelease(later, capture)
        } finally {
            exitState.finished()
        }
    }
    return true
}
