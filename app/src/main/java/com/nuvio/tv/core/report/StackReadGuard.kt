package com.nuvio.tv.core.report

import android.os.Build
import android.os.Process
import android.os.SystemClock
import java.io.FileInputStream

/**
 * Reading another thread's stack stops that thread first. Newer Android ends the whole app when it cannot stop within
 * four seconds, and a thread whose memory is being read back from swap or storage may not. So nothing is read then.
 */
internal object StackReadGuard {
    const val SKIPPED = "not read, memory is being read back"
    private const val LOOK_AGAIN_MS = 20L

    internal data class Look(val state: Char, val pagesRead: Long)

    /** Waits a moment between two looks, so not for the screen thread. */
    fun mayRead(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val app = "/proc/self/stat"
        val screen = "/proc/self/task/${Process.myPid()}/stat"
        val before = listOf(look(app), look(screen))
        SystemClock.sleep(LOOK_AGAIN_MS)
        return mayRead(before, listOf(look(app), look(screen)))
    }

    internal fun mayRead(before: List<Look?>, after: List<Look?>): Boolean =
        (before + after).none { it?.state == 'D' } &&
            before.zip(after).none { (was, now) -> was != null && now != null && now.pagesRead > was.pagesRead }

    /** The state letter and the major faults of a /proc stat line; its bracketed name may hold spaces and brackets. */
    internal fun parse(stat: String): Look? {
        val fields = stat.substringAfterLast(") ", "").split(' ')
        val state = fields.firstOrNull()?.singleOrNull() ?: return null
        return Look(state, fields.getOrNull(MAJOR_FAULTS)?.toLongOrNull() ?: return null)
    }

    private fun look(path: String): Look? = try {
        val buffer = ByteArray(1024)
        val length = FileInputStream(path).use { it.read(buffer) }
        if (length > 0) parse(String(buffer, 0, length)) else null
    } catch (_: Exception) {
        null
    }

    private const val MAJOR_FAULTS = 9
}
