package com.nuvio.tv.ui.screens.player.audiosync

import android.app.ActivityManager
import android.content.Context

/** Device limits for sampling audio across the film over extra connections. */
internal object SpotConnections {
    /** 2 GB boxes report a little under 2 GB; the same line the Live TV previews use. */
    private const val LOW_MEMORY_BYTES = 2_560L * 1024 * 1024

    /** The speech model holds well over its 74 MB download while it listens; too much beside a film on a 1 GB box. */
    private const val SPEECH_MODEL_MIN_BYTES = 1_536L * 1024 * 1024

    fun isLowMemoryTv(context: Context): Boolean {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return true
        if (manager.isLowRamDevice) return true
        val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        return info.totalMem in 1 until LOW_MEMORY_BYTES
    }

    @Volatile
    private var speechModelAllowed: Boolean? = null

    fun canHoldSpeechModel(context: Context): Boolean = speechModelAllowed ?: run {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = manager?.let { ActivityManager.MemoryInfo().also(it::getMemoryInfo) }
        val allowed = manager != null && !manager.isLowRamDevice && (info?.totalMem ?: 0L) >= SPEECH_MODEL_MIN_BYTES
        speechModelAllowed = allowed
        allowed
    }
}
