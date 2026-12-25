package com.nuvio.tv.data.repository

import android.os.Debug
import android.os.Process
import com.nuvio.tv.core.report.ReportBusy
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * How hard memory was worked: what was allocated, and how many pages had to be read back from swap or storage, by the
 * whole app and by the screen thread. A freeze that waits for memory to come back shows here and nowhere else.
 */
internal data class MemoryWork(
    val allocatedBytes: Long,
    val blockingCount: Long,
    val blockingMs: Long,
    val pagesRead: Long,
    val screenPagesRead: Long
) {
    /** Reads into one kept buffer, as it runs once a second. Not shared between threads. */
    class Reader {
        private val buffer = ByteArray(1024)
        private val screenPath = "/proc/self/task/${Process.myPid()}/stat"

        fun read(): MemoryWork = MemoryWork(
            stat("art.gc.bytes-allocated"),
            stat("art.gc.blocking-gc-count"),
            stat("art.gc.blocking-gc-time"),
            pages("/proc/self/stat"),
            pages(screenPath)
        )

        private fun stat(name: String): Long = runCatching { Debug.getRuntimeStat(name)?.toLongOrNull() }.getOrNull() ?: -1L

        private fun pages(path: String): Long = try {
            majorFaults(buffer, FileInputStream(path).use { it.read(buffer) })
        } catch (_: Exception) {
            -1L
        }
    }

    companion object {
        private const val MB = 1024L * 1024L
        /** Field 12 of /proc/<pid>/stat, counted from the state field that follows the bracketed name. */
        private const val MAJOR_FAULTS_AFTER_NAME = 9
        private const val SPACE = ' '.code.toByte()
        private const val NAME_END = ')'.code.toByte()
        private const val ZERO = '0'.code

        /** The major faults in the first [length] bytes of a stat file, or -1. The name may hold spaces and brackets. */
        fun majorFaults(stat: ByteArray, length: Int): Long {
            var at = length - 1
            while (at >= 0 && stat[at] != NAME_END) at--
            if (at < 0) return -1L
            at += 2
            repeat(MAJOR_FAULTS_AFTER_NAME) {
                while (at < length && stat[at] != SPACE) at++
                at++
            }
            val from = at
            var value = 0L
            while (at < length) {
                val digit = stat[at] - ZERO
                if (digit !in 0..9) break
                value = value * 10 + digit
                at++
            }
            // Cut off right after the digits, the number may be only part of one.
            return if (at > from && at < length) value else -1L
        }

        /** What moved between two readings; parts the box does not report are left out, and null when none is left. */
        fun describe(before: MemoryWork?, now: MemoryWork): String? {
            if (before == null) return null
            val parts = ArrayList<String>(3)
            grown(before.allocatedBytes, now.allocatedBytes)?.let { parts += "${it / MB} MB allocated" }
            val runs = grown(before.blockingCount, now.blockingCount)
            val ms = grown(before.blockingMs, now.blockingMs)
            if (runs != null && ms != null) parts += "$runs blocking collections $ms ms"
            grown(before.pagesRead, now.pagesRead)?.let { pages ->
                val screen = grown(before.screenPagesRead, now.screenPagesRead)?.let { " (screen thread $it)" }.orEmpty()
                parts += "$pages pages read back$screen"
            }
            return parts.takeIf { it.isNotEmpty() }?.joinToString(", ")
        }

        private fun grown(before: Long, now: Long): Long? = if (before >= 0 && now >= before) now - before else null
    }
}

/** The highest Java heap since the last snapshot and what ran then; a snapshot a minute misses a short spike. */
internal class HeapPeak {
    private var peakMb = -1L
    private var atWallMs = 0L
    private var busy = 0

    @Synchronized
    fun note(usedMb: Long, wallMs: Long, busyNow: Int) {
        if (usedMb <= peakMb) return
        peakMb = usedMb
        atWallMs = wallMs
        busy = busyNow
    }

    /** The line for this minute; the next one starts from nothing. */
    @Synchronized
    fun take(): String? {
        if (peakMb < 0) return null
        val line = "Java heap peak: $peakMb MB at ${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(atWallMs))}${busyText(busy)}"
        peakMb = -1L
        return line
    }

    companion object {
        val shared = HeapPeak()

        fun busyText(flags: Int): String {
            val names = buildList {
                if (flags and ReportBusy.SYNC != 0) add("account sync")
                if (flags and ReportBusy.SUBTITLE_SYNC != 0) add("subtitle sync")
            }
            return if (names.isEmpty()) "" else ", during ${names.joinToString(" and ")}"
        }
    }
}
