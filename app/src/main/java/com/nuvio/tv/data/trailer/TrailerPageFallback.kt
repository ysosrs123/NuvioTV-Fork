package com.nuvio.tv.data.trailer

import android.app.ActivityManager
import android.content.Context

/**
 * The title page fallback starts a WebView on the screen thread. On a small box, or one short of memory, that can
 * hold the screen for seconds, so the trailer is skipped there instead.
 */
internal object TrailerPageFallback {
    const val SMALL_BOX_BYTES = 2560L * 1024L * 1024L
    const val LOW_AVAILABLE_BYTES = 400L * 1024L * 1024L

    fun allowed(totalMemBytes: Long, availMemBytes: Long, lowMemory: Boolean): Boolean {
        if (lowMemory) return false
        if (totalMemBytes in 1 until SMALL_BOX_BYTES) return false
        return availMemBytes <= 0L || availMemBytes >= LOW_AVAILABLE_BYTES
    }

    fun allowed(context: Context): Boolean = runCatching {
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        allowed(info.totalMem, info.availMem, info.lowMemory)
    }.getOrDefault(true)
}
