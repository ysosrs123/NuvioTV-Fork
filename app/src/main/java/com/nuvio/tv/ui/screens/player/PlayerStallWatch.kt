package com.nuvio.tv.ui.screens.player

import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.nuvio.tv.core.report.PlaybackRecorder
import com.nuvio.tv.core.report.RecorderEvent
import com.nuvio.tv.core.report.StackReadGuard
import com.nuvio.tv.core.report.StallProbe
import com.nuvio.tv.core.report.StallStackLine
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/**
 * While a film plays, notes in the recorder where the player's own thread (and the loading or MPV thread beside it)
 * stood when that thread stopped answering for a moment, and where the screen's main thread stood when it was held up
 * for longer. The position loops say which player is active; the asking and the stack reading run on one background
 * thread of their own, every 100 ms, and stop fifteen seconds after the last position tick, letting go of the player.
 * The position loop runs on the main thread, so a main thread held up for several seconds is still watched.
 * A quarter of a second already costs frames at 24 fps, so that counts for the player's thread.
 */
internal object PlayerStallWatch {
    private const val EVERY_MS = 100L
    private const val STALL_MS = 250L
    private const val MAIN_STALL_MS = 700L
    private const val IDLE_STOP_MS = 15_000L

    private class Target(
        val label: String,
        val key: Any,
        val ask: (Runnable) -> Boolean,
        val stackOf: () -> Array<StackTraceElement>?,
        val others: String?
    )

    private val probe = StallProbe(stallMs = STALL_MS, askEveryMs = EVERY_MS)
    private val mainProbe = StallProbe(stallMs = MAIN_STALL_MS, askEveryMs = EVERY_MS)
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val executor by lazy {
        Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "arc-stall-watch").apply { isDaemon = true } }
    }
    @Volatile private var target: Target? = null
    @Volatile private var state: String = ""
    @Volatile private var lastActiveMs = 0L
    private var task: ScheduledFuture<*>? = null
    private var exoPlayer: WeakReference<ExoPlayer>? = null
    private var exoHandler: Handler? = null

    @OptIn(UnstableApi::class)
    fun exoActive(player: ExoPlayer, firstFrame: Boolean) {
        synchronized(this) {
            if (exoPlayer?.get() !== player) {
                val handler = runCatching { Handler(player.playbackLooper) }.getOrNull() ?: return
                exoPlayer = WeakReference(player)
                exoHandler = handler
                val thread = handler.looper.thread
                target = Target("playback", System.identityHashCode(player), { thread.isAlive && handler.post(it) }, { thread.stackTrace }, "loading")
            }
        }
        state = stateOf(player.playbackState, firstFrame)
        active()
    }

    /** [sessionKey] changes with each MPV player, so each player starts its line count again. */
    fun mpvActive(worker: MpvWorker, sessionKey: Int, firstFrame: Boolean) {
        val key = "mpv" to sessionKey
        synchronized(this) {
            if (target?.key != key) {
                exoPlayer = null
                exoHandler = null
                target = Target("mpv-worker", key, { worker.probe(it) }, { threadNamed("mpv-worker")?.stackTrace }, null)
            }
        }
        state = "state=mpv first_frame=${if (firstFrame) "yes" else "no"}"
        active()
    }

    internal fun stateOf(playbackState: Int, firstFrame: Boolean): String {
        val name = when (playbackState) {
            Player.STATE_BUFFERING -> "buffering"
            Player.STATE_READY -> "ready"
            Player.STATE_ENDED -> "ended"
            else -> "idle"
        }
        return "state=$name first_frame=${if (firstFrame) "yes" else "no"}"
    }

    private fun active() {
        lastActiveMs = SystemClock.elapsedRealtime()
        synchronized(this) {
            if (task == null) {
                task = runCatching {
                    executor.scheduleWithFixedDelay({ runCatching { check() } }, EVERY_MS, EVERY_MS, TimeUnit.MILLISECONDS)
                }.getOrNull()
            }
        }
    }

    private fun check() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastActiveMs > IDLE_STOP_MS) {
            synchronized(this) {
                task?.cancel(false)
                task = null
                target = null
                exoPlayer = null
                exoHandler = null
            }
            return
        }
        val current = target ?: return
        probe.follow(current.key)
        val gc = Debug.getRuntimeStat("art.gc.blocking-gc-time")?.toLongOrNull() ?: -1L
        checkMain(now, current.key, gc)
        val stall = probe.tick(now, gc, current.ask) ?: return
        val shownState = state
        if (!StackReadGuard.mayRead()) {
            write(current.label, stall, "$shownState stack=${StackReadGuard.SKIPPED}", null, 0)
            return
        }
        write(current.label, stall, shownState, runCatching(current.stackOf).getOrNull(), StallStackLine.PLAYBACK_FRAMES)
        current.others?.let { label ->
            threadsLabelled(label).take(2).forEach {
                write(label, stall, shownState, runCatching { it.stackTrace }.getOrNull(), StallStackLine.OTHER_FRAMES)
            }
        }
    }

    private fun checkMain(now: Long, key: Any, gc: Long) {
        mainProbe.follow(key)
        val stall = mainProbe.tick(now, gc) { mainHandler.post(it) } ?: return
        if (!StackReadGuard.mayRead()) {
            write("main", stall, "$state stack=${StackReadGuard.SKIPPED}", null, 0)
            return
        }
        write("main", stall, state, runCatching { Looper.getMainLooper().thread.stackTrace }.getOrNull(), StallStackLine.PLAYBACK_FRAMES)
    }

    private fun allThreads(): List<Thread> {
        var group = Thread.currentThread().threadGroup
        while (group?.parent != null) group = group.parent
        val root = group ?: return emptyList()
        val all = arrayOfNulls<Thread>(root.activeCount() * 2 + 16)
        val n = runCatching { root.enumerate(all, true) }.getOrDefault(0)
        return all.take(n).filterNotNull()
    }

    private fun threadNamed(name: String): Thread? = allThreads().firstOrNull { it.name == name }

    private fun threadsLabelled(label: String): List<Thread> = allThreads().filter { StallStackLine.labelOf(it.name) == label }

    private fun write(label: String, stall: StallProbe.Stall, state: String, stack: Array<StackTraceElement>?, max: Int) {
        PlaybackRecorder.event(RecorderEvent.STALL, StallStackLine.line(label, stall, state, stack, max))
    }
}
