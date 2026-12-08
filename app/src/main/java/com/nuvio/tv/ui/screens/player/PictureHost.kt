package com.nuvio.tv.ui.screens.player

import android.view.SurfaceView
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

/** Where the picture of the running player is drawn, and whether frames can reach it. */
internal object PictureHost {
    data class State(
        val hasView: Boolean,
        val attached: Boolean,
        val boundToPlayer: Boolean,
        val surfaceValid: Boolean,
        val width: Int,
        val height: Int,
        val rendered: Int,
        val skipped: Int,
        val dropped: Int,
    )

    /** Without a surface frames are only ever skipped; drops beside the skips mean a decoder that is catching up. */
    fun needsRebuild(state: State): Boolean =
        !state.hasView || !state.attached || !state.boundToPlayer || !state.surfaceValid ||
            (state.rendered == 0 && state.skipped > 0 && state.dropped == 0)

    fun line(state: State, playerId: Int): String =
        "picture_host player=${Integer.toHexString(playerId)} view=${state.hasView} attached=${state.attached} " +
            "bound=${state.boundToPlayer} surface=${state.surfaceValid} size=${state.width}x${state.height} " +
            "rendered=${state.rendered} skipped=${state.skipped} dropped=${state.dropped}"

    fun read(view: PlayerView?, player: ExoPlayer): State {
        val surfaceView = view?.videoSurfaceView
        val counters = player.videoDecoderCounters
        return State(
            hasView = view != null,
            attached = view?.isAttachedToWindow == true,
            boundToPlayer = view?.player === player,
            surfaceValid = when (surfaceView) {
                null -> false
                is SurfaceView -> surfaceView.holder.surface?.isValid == true
                else -> true
            },
            width = surfaceView?.width ?: 0,
            height = surfaceView?.height ?: 0,
            rendered = counters?.renderedOutputBufferCount ?: 0,
            skipped = counters?.skippedOutputBufferCount ?: 0,
            dropped = counters?.droppedBufferCount ?: 0,
        )
    }
}
