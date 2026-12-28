package com.nuvio.tv.livetv.ui

import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView

internal val LocalLiveVideoTargets = staticCompositionLocalOf<LiveVideoTargets?> { null }

/**
 * One owner for overlapping Live TV and Sports destinations in a navigation host.
 * Media3 must see the incoming output before the outgoing one is cleared. In particular,
 * neither a 1dp placeholder nor a late layout of the outgoing view may take the picture.
 * All calls and Android surface callbacks run on the UI thread.
 */
internal class LiveVideoTargets {
    private val targets = mutableListOf<Target>()

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    inner class Target(val view: PlayerView, val player: Player, val attached: () -> Unit) :
        SurfaceHolder.Callback, View.OnLayoutChangeListener {
        private val holder = (view.videoSurfaceView as? SurfaceView)?.holder

        fun register() {
            targets.add(this)
            holder?.addCallback(this)
            view.addOnLayoutChangeListener(this)
            tryAttach()
        }

        fun unregister() {
            targets.remove(this)
            holder?.removeCallback(this)
            view.removeOnLayoutChangeListener(this)
            if (view.player === player) {
                targets.lastOrNull { it.player === player }?.tryAttach(view)
                if (view.player === player) view.player = null
            }
        }

        private fun tryAttach(previous: PlayerView? = null) {
            if (view.player === player || targets.lastOrNull { it.player === player } !== this) return
            val placeholder = view.resources.displayMetrics.density.toInt().coerceAtLeast(1) + 1
            if (holder != null && (!holder.surface.isValid || view.width <= placeholder || view.height <= placeholder ||
                    holder.surfaceFrame.width() <= placeholder || holder.surfaceFrame.height() <= placeholder)) return
            val old = previous ?: targets.lastOrNull { it.view.player === player }?.view
            PlayerView.switchTargetView(player, old, view)
            attached()
        }

        override fun surfaceCreated(holder: SurfaceHolder) = tryAttach()
        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = tryAttach()
        override fun surfaceDestroyed(holder: SurfaceHolder) = Unit
        override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int,
            oldL: Int, oldT: Int, oldR: Int, oldB: Int) = tryAttach()
    }
}
