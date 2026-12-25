package com.nuvio.tv.core.image

import android.content.Context
import android.util.Log
import coil3.SingletonImageLoader
import com.nuvio.tv.core.player.BufferSizing
import com.nuvio.tv.data.repository.OpenFilesGuard
import com.nuvio.tv.ui.brand.ArcBrandArt
import com.nuvio.tv.ui.components.releaseBadgeImageMemory
import com.nuvio.tv.ui.screens.player.PlaybackRuntimeCounters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * On a 2 GB box a film starts with Home's decoded posters and backdrops still in memory. They are let go before the
 * buffer is sized, so the buffer and the thumbnails get that memory; the screens load them again from the disk cache.
 */
object PictureMemoryRelease {
    private const val TAG = "PictureMemory"
    private const val MB = 1024L * 1024L
    /** The longest the player build waits for the release, so the buffer is sized with the pictures gone; it carries on in the background after that. */
    private const val WAIT_MS = 500L
    /** Home's pictures go a little after the first frame, once the start of the film has settled. */
    private const val DURING_FILM_DELAY_MS = 5_000L
    /** Boxes sold as 3 GB or less; 4 GB boxes report well above this. */
    private const val THREE_GB_BOX_RAM_BYTES = 3_072L * MB
    /** With this much of Arc in swap a full collection reads it all back first and can hold the screen for seconds. */
    internal const val SWAPPED_SKIP_GC_KB = 32L * 1024L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun releasesBeforePlayback(totalRamBytes: Long): Boolean = BufferSizing.isSmallBox(totalRamBytes)

    suspend fun releaseBeforePlayback(context: Context, totalRamBytes: Long) {
        if (!releasesBeforePlayback(totalRamBytes)) return
        val app = context.applicationContext
        val work = scope.async { release(app, Reason.BEFORE_PLAYBACK) }
        withTimeoutOrNull(WAIT_MS) { work.await() }
    }

    /** Once a film plays, boxes of 3 GB or less, and any box Android has warned, keep none of Home's pictures in memory. */
    fun releasesDuringFilm(totalRamBytes: Long, warned: Boolean): Boolean =
        warned || totalRamBytes <= THREE_GB_BOX_RAM_BYTES

    @Volatile private var duringFilm: Job? = null

    fun releaseDuringFilm(context: Context, totalRamBytes: Long) {
        if (!releasesDuringFilm(totalRamBytes, warned = false)) return
        val app = context.applicationContext
        scheduleDuringFilm(scope) { release(app, Reason.DURING_FILM) }
    }

    internal fun scheduleDuringFilm(scope: CoroutineScope, action: () -> Unit) {
        duringFilm?.cancel()
        duringFilm = scope.launch {
            delay(DURING_FILM_DELAY_MS)
            action()
        }
    }

    /** The player closed before the release ran: Home is back on screen and keeps its pictures. */
    fun cancelDuringFilm() {
        duringFilm?.cancel()
        duringFilm = null
    }

    /** Android sends warnings in bursts; one release covers every warning within this of the first. */
    private const val WARNING_RELEASE_GAP_MS = 5_000L
    @Volatile private var lastWarningReleaseMs = Long.MIN_VALUE / 2

    internal fun warningReleaseDue(nowMs: Long, lastReleaseMs: Long): Boolean =
        nowMs - lastReleaseMs >= WARNING_RELEASE_GAP_MS

    /** A background-level memory warning while a film is open: the same release on any box, once per burst. */
    fun releaseOnWarning(context: Context) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (!warningReleaseDue(now, lastWarningReleaseMs)) return
        lastWarningReleaseMs = now
        val app = context.applicationContext
        scope.launch { release(app, Reason.ON_WARNING) }
    }

    /** Android's last memory warning while a film plays: the same release, in the background. */
    fun releaseOnLastWarning(context: Context) {
        val app = context.applicationContext
        scope.launch { release(app, Reason.ON_LOW_MEMORY) }
    }

    /** A 32-bit process near the end of its address space while nothing plays: the same release, on the caller's thread. */
    fun releaseForAddressSpace(context: Context) = release(context.applicationContext, Reason.ADDRESS_SPACE)

    internal enum class Reason(val label: String) {
        BEFORE_PLAYBACK("before playback"),
        DURING_FILM("during film"),
        ON_WARNING("on memory warning"),
        ON_LOW_MEMORY("on low memory"),
        ADDRESS_SPACE("address space low")
    }

    /**
     * A forced collection only where memory is read straight after it: the buffer is sized from it before playback, and
     * Android's last warning needs it back now. Otherwise ART collects the bitmaps on its own within seconds.
     */
    internal fun forcesCollection(reason: Reason, swapKb: () -> Long?): Boolean = when (reason) {
        Reason.BEFORE_PLAYBACK, Reason.ON_LOW_MEMORY, Reason.ADDRESS_SPACE -> true
        Reason.ON_WARNING -> false
        Reason.DURING_FILM -> (swapKb() ?: 0L) <= SWAPPED_SKIP_GC_KB
    }

    /** An empty cache is not proof the pictures are gone: ones dropped earlier keep their open handles until a collection. */
    internal fun worthwhile(heldBytes: Long, manyOpenFiles: Boolean, reason: Reason): Boolean =
        heldBytes > 0L || (manyOpenFiles && reason != Reason.ON_WARNING && reason != Reason.DURING_FILM)

    /** Long enough for a collection's finishers to close the pictures it found. */
    private const val COUNT_AGAIN_MS = 3_000L

    private class Released(val atMs: Long, val text: String) {
        @Volatile var openFilesAfter: Int? = null
    }

    @Volatile private var lastRelease: Released? = null

    /** The latest release for reports, so a high count of picture buffers can be read against it. */
    fun lastReleaseLine(nowMs: Long = android.os.SystemClock.elapsedRealtime()): String? =
        lastRelease?.let { releaseLine(it.text, it.openFilesAfter, nowMs - it.atMs) }

    /** Still high after a collection means something holds the pictures; a drop means they were only waiting for one. */
    internal fun releaseLine(text: String, openFilesAfter: Int?, agoMs: Long): String =
        "Picture release: $text, ${openFilesAfter?.let { "${COUNT_AGAIN_MS / 1000} s later $it" } ?: "not counted again"}, " +
            "${agoMs.coerceAtLeast(0L) / 1000} s ago"

    private fun readSwapKb(): Long? = runCatching {
        File("/proc/self/status").useLines { lines -> lines.firstOrNull { it.startsWith("VmSwap:") } }
    }.getOrNull()?.let { PlaybackRuntimeCounters.procStatusKb(it, "VmSwap") }

    private fun release(context: Context, reason: Reason) {
        val before = BufferSizing.read(context)
        val held = runCatching {
            val cache = SingletonImageLoader.get(context).memoryCache
            val size = cache?.size ?: 0L
            cache?.clear()
            size
        }.getOrDefault(0L)
        runCatching { releaseBadgeImageMemory() }
        runCatching { ArcBrandArt.release() }
        val openFiles = OpenFilesGuard.count()
        if (!worthwhile(held, openFiles >= OpenFilesGuard.HIGH, reason)) return
        var swapKb: Long? = null
        val collect = forcesCollection(reason) { readSwapKb().also { swapKb = it } }
        if (collect) Runtime.getRuntime().gc()
        val released = Released(
            android.os.SystemClock.elapsedRealtime(),
            "${reason.label}, cache ${held / MB} MB, collected ${if (collect) "yes" else "no"}, open files before $openFiles"
        )
        lastRelease = released
        scope.launch {
            delay(COUNT_AGAIN_MS)
            released.openFilesAfter = OpenFilesGuard.count()
        }
        val after = BufferSizing.read(context)
        Log.i(TAG, "MEMORY_RELEASE: pictures freed ${reason.label} cacheMb=${held / MB} " +
            "beforeAvailMb=${before?.availMb ?: -1} afterAvailMb=${after?.availMb ?: -1} gc=$collect" +
            swapKb?.let { " swapMb=${it / 1024}" }.orEmpty())
    }
}
