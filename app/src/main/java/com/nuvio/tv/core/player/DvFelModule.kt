package com.nuvio.tv.core.player

import android.os.SystemClock
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Whether a dvfel FEL module (the Zygisk modules for the Fire TV Cube 3 and onn boxes) is loaded into this process.
 * Needs no root: the module's FEL library shows up in this process's own memory map once it is loaded.
 */
internal object DvFelModule {
    private const val RECHECK_MS = 5_000L
    private const val DEV_NODE = "/dev/dvfel"

    @Volatile private var loaded = false
    @Volatile private var checkedAtMs = 0L
    private val busy = AtomicBoolean(false)
    private val reader = Executors.newSingleThreadExecutor { task ->
        Thread(task, "dv-fel-module").apply { isDaemon = true }
    }

    fun mapsShowModule(lines: Sequence<String>): Boolean =
        lines.any { line -> line.lowercase(Locale.ROOT).let { it.contains("dvfelplay") || it.contains("libdvfel") } }

    /** Last answer, never blocking; re-reads the map in the background at most every [RECHECK_MS] until found. */
    fun loaded(): Boolean {
        if (loaded) return true
        val now = SystemClock.elapsedRealtime()
        if ((checkedAtMs == 0L || now - checkedAtMs >= RECHECK_MS) && busy.compareAndSet(false, true)) {
            reader.execute {
                try { checkNow() } finally { busy.set(false) }
            }
        }
        return loaded
    }

    /** Blocking read of the memory map. Call it off the main and playback threads. */
    fun checkNow(): Boolean {
        if (!loaded) {
            loaded = runCatching { File("/proc/self/maps").useLines { mapsShowModule(it) } }.getOrDefault(false)
            checkedAtMs = SystemClock.elapsedRealtime()
        }
        return loaded
    }

    fun devNodePresent(): Boolean = runCatching { File(DEV_NODE).exists() }.getOrDefault(false)
}
