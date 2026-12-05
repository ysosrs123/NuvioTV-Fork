package com.nuvio.tv.ui.screens.player

import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player

/**
 * Wraps a [Player] so that [getBufferedPercentage] never throws when
 * Media3 [MediaSession] internals call [androidx.media3.common.util.Util.percentInt].
 * [onSessionPlayPause] hears play and pause that arrive from outside the app (TV remote over HDMI, the system).
 * While [leaving] is true the player has been stopped on Back and waits for its release: a play key from outside
 * would prepare the film again under the screen returned to, so start commands do nothing.
 */
internal class SafeMediaSessionPlayer(
    player: Player,
    private val onSessionPlayPause: (playing: Boolean) -> Unit = {},
    private val leaving: () -> Boolean = { false },
) : ForwardingPlayer(player) {

    override fun play() {
        if (leaving()) return
        onSessionPlayPause(true)
        super.play()
    }

    override fun prepare() {
        if (leaving()) return
        super.prepare()
    }

    override fun pause() {
        onSessionPlayPause(false)
        super.pause()
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (playWhenReady && leaving()) return
        onSessionPlayPause(playWhenReady)
        super.setPlayWhenReady(playWhenReady)
    }

    override fun getBufferedPercentage(): Int {
        return try {
            super.getBufferedPercentage().coerceIn(0, 100)
        } catch (_: IllegalArgumentException) {
            // Util.percentInt overflow — live stream with huge bufferedPosition
            100
        }
    }
}
