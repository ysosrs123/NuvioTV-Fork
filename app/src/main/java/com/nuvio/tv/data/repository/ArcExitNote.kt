package com.nuvio.tv.data.repository

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import java.util.concurrent.ConcurrentHashMap

/**
 * A short note Android keeps with the record of how this run ended (Android 11 and later), so a native crash
 * that leaves no Arc stack still says what was running. Only part names and formats go in, never titles or links.
 */
object ArcExitNote {
    private const val MAX_BYTES = 128
    private const val LINE_PREFIX = "Running at exit: "

    private val parts = ConcurrentHashMap<String, String>()
    @Volatile private var activityManager: ActivityManager? = null

    fun install(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        activityManager = context.getSystemService(ActivityManager::class.java)
    }

    fun set(key: String, value: String?) {
        if (value == null) parts.remove(key) else parts[key] = value
        val manager = activityManager ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching { manager.setProcessStateSummary(summary(parts.toSortedMap())) }
    }

    internal fun summary(parts: Map<String, String>): ByteArray {
        val text = parts.entries.joinToString("; ") { "${it.key}=${it.value}" }
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= MAX_BYTES) return bytes
        var end = MAX_BYTES
        while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) end--
        return bytes.copyOf(end)
    }

    internal fun line(summary: ByteArray?): String? =
        summary?.takeIf { it.isNotEmpty() }?.let { LINE_PREFIX + String(it, Charsets.UTF_8) }
}
