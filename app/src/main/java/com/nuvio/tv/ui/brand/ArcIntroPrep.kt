package com.nuvio.tv.ui.brand

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.nuvio.tv.core.util.StartupLatencyTrace
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Where the entrance is on its way to the screen; read from the main thread while the intro thread moves it on. */
enum class ArcIntroStage { Waiting, Preparing, Ready, Drawn, Failed }

/**
 * One piece of work done ahead of its use, keyed so a result made for something else is never handed out. A newer key
 * takes the place of an older one: the older work is skipped, or told it is no longer wanted, and its result is let go.
 * A result is held only until it is taken, or for [unusedMs] when nobody takes it. Work warmed with `hold` is kept
 * for as long as the screen that asked for it is up, and gets its [unusedMs] from [release] on.
 */
internal class AheadOfTime<K : Any, V : Any>(
    private val execute: (Runnable) -> Unit,
    private val schedule: (Long, Runnable) -> Unit,
    private val unusedMs: Long
) {
    sealed interface Take<out V> {
        data object Miss : Take<Nothing>
        data object Failed : Take<Nothing>
        data object Late : Take<Nothing>
        data class Hit<V>(val value: V) : Take<V>
    }

    private class Slot<K, V>(val key: K, var held: Boolean) {
        val done = CountDownLatch(1)
        var value: V? = null
        var replaced = false
    }

    private fun letGoLater(s: Slot<K, V>) = schedule(unusedMs, Runnable {
        synchronized(lock) {
            if (s.held) return@Runnable
            if (slot === s) slot = null
            s.value = null
        }
    })

    private val lock = Any()
    private var slot: Slot<K, V>? = null

    /**
     * Starts [make] for [key] unless that key is already done or on its way. False when nothing new was started.
     * [make] gets a check that turns true once its result is no longer wanted, so it can stop early.
     */
    fun warm(key: K, hold: Boolean = false, make: (stale: () -> Boolean) -> V?): Boolean {
        val s = synchronized(lock) {
            if (slot?.key == key) return false
            slot?.let { old -> old.replaced = true; old.value = null }
            Slot<K, V>(key, hold).also { slot = it }
        }
        val stale = { synchronized(lock) { s.replaced } }
        execute(Runnable {
            try {
                if (stale()) return@Runnable
                val made = runCatching { make(stale) }.getOrNull()
                synchronized(lock) { if (!s.replaced) s.value = made }
            } finally {
                s.done.countDown()
            }
            if (!synchronized(lock) { s.held }) letGoLater(s)
        })
        return true
    }

    /** The screen that had its work held is gone: what nobody took is let go after [unusedMs]. */
    fun release() {
        val s = synchronized(lock) { slot?.takeIf { it.held }?.also { it.held = false } } ?: return
        letGoLater(s)
    }

    /**
     * Hands over the work for [key], waiting up to [waitMs] while it still runs. Work still running after that is told
     * it is no longer wanted and reported as [Take.Late]. Blocking; call off the main thread.
     */
    fun take(key: K, waitMs: Long = Long.MAX_VALUE): Take<V> {
        val s = synchronized(lock) { slot?.takeIf { it.key == key }?.also { slot = null } } ?: return Take.Miss
        if (!s.done.await(waitMs, TimeUnit.MILLISECONDS)) {
            synchronized(lock) { s.replaced = true; s.value = null }
            return Take.Late
        }
        val v = synchronized(lock) { s.value.also { s.value = null } }
        return v?.let { Take.Hit(it) } ?: Take.Failed
    }
}

/** The entrance palette a profile's saved theme gives, or null when it cannot be known ahead (none saved, or custom colours). */
internal fun introPaletteFor(theme: com.nuvio.tv.domain.model.AppTheme?): ArcPalette? =
    theme?.takeIf { it != com.nuvio.tv.domain.model.AppTheme.CUSTOM }?.let { ArcPalette.forTheme(it) }

/** Prepares the entrance art as soon as the theme is known, so the ident does not wait for it. */
object ArcIntroPrep {
    private const val Tag = "ArcIntro"
    private const val UnusedMs = 30_000L
    private val main = Handler(Looper.getMainLooper())
    private val worker = ThreadPoolExecutor(0, 1, 5, TimeUnit.SECONDS, LinkedBlockingQueue()) { r -> Thread(r, "ArcIntroPrep") }
    private val ahead = AheadOfTime<String, ArcIgnitionScene>(worker::execute, { ms, r -> main.postDelayed(r, ms) }, UnusedMs)

    private fun key(palette: ArcPalette, pixelScale: Float, stone: Boolean) = "${palette.key}@$pixelScale${if (stone) "+stone" else ""}"

    /** Where the Obsidian mark is kept between starts. */
    internal fun markFolder(context: Context): java.io.File? =
        java.io.File(context.applicationContext.cacheDir, "intro").takeIf { it.isDirectory || it.mkdirs() }

    @Volatile private var workerTid = 0

    /** The entrance is about to need its art: work started [early] stops yielding to the screen in front of it. */
    fun hurry() {
        val tid = workerTid
        if (tid != 0) runCatching { Process.setThreadPriority(tid, Process.THREAD_PRIORITY_DEFAULT) }
    }

    /**
     * [width] x [height] is the size the ident will have, the activity's content; 0 falls back to the display.
     * [early] is for work begun while another screen is still in use: it runs at background priority until [hurry],
     * and its result is kept until [leftEarlyScreen], however long that screen stays up.
     */
    fun warm(context: Context, palette: ArcPalette, width: Int, height: Int, early: Boolean = false, stone: Boolean = palette == ArcPalette.Obsidian) {
        val app = context.applicationContext
        if (ArcIntroPlan.stillOnDevice(app) || !IntroSurfaceGuard.surfaceAllowed(app)) return
        val metrics = app.resources.displayMetrics
        val w = if (width > 0) width else metrics.widthPixels
        val h = if (height > 0) height else metrics.heightPixels
        val light = ArcIntroTier.forDevice(app).reducedBuffer
        val pixelScale = ArcIgnitionView.bufferScaleFor(w, h, light)
        ahead.warm(key(palette, pixelScale, stone), hold = early) { stale ->
            val begin = SystemClock.elapsedRealtime()
            workerTid = Process.myTid()
            runCatching { Process.setThreadPriority(if (early) Process.THREAD_PRIORITY_BACKGROUND else Process.THREAD_PRIORITY_DEFAULT) }
            StartupLatencyTrace.cold("intro_ahead_start", "${palette.key}${if (stone) " stone" else ""}${if (early) " early" else ""}")
            runCatching { ArcIgnitionScene.prepare(app.resources, palette, pixelScale, light, keepGoing = { !stale() }, stone = stone, markCache = markFolder(app)) }
                .onFailure { if (!stale()) Log.w(Tag, "prepare ahead failed", it) }
                .getOrNull()
                .also {
                    workerTid = 0
                    val outcome = if (stale()) "dropped" else "ok=${it != null}"
                    StartupLatencyTrace.cold("intro_ahead_end", "${palette.key} ${SystemClock.elapsedRealtime() - begin} ms $outcome")
                }
        }
    }

    /** The screen the [warm] `early` work was begun on is gone. */
    fun leftEarlyScreen() = ahead.release()

    internal fun take(palette: ArcPalette, pixelScale: Float, waitMs: Long, stone: Boolean): AheadOfTime.Take<ArcIgnitionScene> {
        hurry()
        return ahead.take(key(palette, pixelScale, stone), waitMs)
    }
}
