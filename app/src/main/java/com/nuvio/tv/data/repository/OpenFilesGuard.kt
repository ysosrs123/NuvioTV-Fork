package com.nuvio.tv.data.repository

import android.os.SystemClock
import android.system.Os
import java.io.File

/**
 * Counts what this process holds open (files, connections, picture buffers). Some TV makers load a library into
 * every app that fails above 1,024, so work that only fills caches steps back well before that.
 */
object OpenFilesGuard {
    const val HIGH = 700
    private const val DESCRIBE_FROM = 600
    private const val REFRESH_MS = 5_000L
    private const val KINDS_SHOWN = 5
    private const val PICTURES_FROM = 200
    private const val MB = 1024L * 1024L

    @Volatile private var lastCount = 0
    @Volatile private var lastAtMs = 0L

    fun count(): Int {
        val now = SystemClock.elapsedRealtime()
        if (lastAtMs != 0L && now - lastAtMs < REFRESH_MS) return lastCount
        lastCount = runCatching { File("/proc/self/fd").list()?.size }.getOrNull() ?: 0
        lastAtMs = now
        return lastCount
    }

    fun isHigh(): Boolean = count() >= HIGH

    /**
     * Lines for the crash snapshot from one pass over the open files: the kinds once the count is worth explaining,
     * and the picture buffers by size once there are [PICTURES_FROM] of them, or any at all while a film plays.
     */
    fun lines(playing: Boolean = false): List<String> {
        val names = runCatching { File("/proc/self/fd").list() }.getOrNull() ?: return emptyList()
        if (names.size < PICTURES_FROM && !playing) return emptyList()
        val targets = names.mapNotNull { fd -> runCatching { fd to Os.readlink("/proc/self/fd/$fd") }.getOrNull() }
        val out = ArrayList<String>(2)
        if (names.size >= DESCRIBE_FROM) out += "Open file kinds: ${names.size} (${kinds(targets.map { it.second })})"
        val pictures = targets.filter { kindOf(it.second) == "picture buffer" }.map { it.first }
        if (pictures.size >= PICTURES_FROM || (playing && pictures.isNotEmpty())) {
            out += pictureSizes(pictures.map { fd ->
                runCatching { fdinfoSize(File("/proc/self/fdinfo/$fd").readText()) }.getOrNull()
            })
        }
        return out
    }

    internal fun fdinfoSize(fdinfo: String): Long? =
        fdinfo.lineSequence().firstOrNull { it.startsWith("size:") }?.substringAfter(':')?.trim()?.toLongOrNull()

    /**
     * Picture buffers by size, from fdinfo where the kernel shows it: posters and Home artwork are under 1 MB, HD
     * video frames 1 to 8 MB, 4K video frames 8 MB and up.
     */
    internal fun pictureSizes(sizes: List<Long?>): String {
        val known = sizes.filterNotNull()
        if (known.isEmpty()) return "Picture buffers: ${sizes.size}, sizes not shown on this box"
        val small = known.count { it < MB }
        val hd = known.count { it in MB until 8 * MB }
        val big = known.count { it >= 8 * MB }
        val unknown = sizes.size - known.size
        return "Picture buffers: ${sizes.size}, under 1 MB $small, 1-8 MB $hd, 8 MB and up $big, " +
            "total ${known.sum() / MB} MB" + if (unknown > 0) ", size unknown $unknown" else ""
    }

    internal fun kinds(targets: List<String>): String =
        targets.groupingBy(::kindOf).eachCount().entries.sortedByDescending { it.value }.take(KINDS_SHOWN)
            .joinToString(", ") { "${it.key} ${it.value}" }

    internal fun kindOf(target: String): String = when {
        target.startsWith("socket:") -> "connection"
        target.contains("dmabuf") || target.contains("dma_buf") -> "picture buffer"
        target.startsWith("anon_inode:") -> target.removePrefix("anon_inode:").trim('[', ']')
        target.startsWith("pipe:") -> "pipe"
        target.startsWith("/dev/ashmem") || target.contains("memfd:") -> "shared memory"
        target.startsWith("/dev/") -> "device"
        target.startsWith("/data/") -> "app file"
        target.startsWith("/") -> "system file"
        else -> "other"
    }
}

/** Where this process's memory sits, for the crash snapshot: the two heap lines alone leave graphics and swap out. */
internal object MemoryDetail {
    fun line(): String? = runCatching {
        val info = android.os.Debug.MemoryInfo()
        android.os.Debug.getMemoryInfo(info)
        val address = File("/proc/self/status").useLines { lines ->
            lines.firstOrNull { it.startsWith("VmSize:") }?.filter(Char::isDigit)?.toLongOrNull()?.div(1024)
        }
        val limit = if (android.os.Process.is64Bit()) null else
            runCatching { com.nuvio.tv.core.player.BufferSizing.addressSpaceLimit32BitMb }.getOrNull()?.toString() ?: "?"
        format(info::getMemoryStat, address, limit, WebViewUse.note(android.os.SystemClock.elapsedRealtime()))
    }.getOrNull()

    /** The first six parts keep their order and wording; readers of older reports match on them. */
    fun format(stat: (String) -> String?, addressMb: Long?, limitMb: String?, webView: String?): String {
        fun mb(key: String) = (stat(key)?.toLongOrNull() ?: -1L).let { if (it < 0) "?" else (it / 1024).toString() }
        return "Memory detail: graphics ${mb("summary.graphics")} MB, native ${mb("summary.native-heap")} MB, code ${mb("summary.code")} MB, " +
            "total ${mb("summary.total-pss")} MB, swapped ${mb("summary.total-swap")} MB, address space ${addressMb ?: "?"} MB" +
            (if (limitMb == null) "" else " of $limitMb MB") +
            ", java ${mb("summary.java-heap")} MB, stack ${mb("summary.stack")} MB, other ${mb("summary.private-other")} MB, " +
            "system ${mb("summary.system")} MB" +
            (webView?.let { ", $it" } ?: "")
    }
}

/** The IMDb trailer look-up's web view: its page is closed after each look-up, the browser engine stays loaded. */
internal object WebViewUse {
    @Volatile private var made = 0
    @Volatile private var lastAtMs = 0L

    fun made(nowMs: Long) {
        made++
        lastAtMs = nowMs
    }

    fun note(nowMs: Long): String? {
        val count = made
        if (count == 0) return null
        return "web view made $count, last ${((nowMs - lastAtMs).coerceAtLeast(0L)) / 60_000} min ago"
    }

    internal fun resetForTest() {
        made = 0
        lastAtMs = 0L
    }
}
