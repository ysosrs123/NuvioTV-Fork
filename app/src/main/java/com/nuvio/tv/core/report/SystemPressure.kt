package com.nuvio.tv.core.report

import java.io.FileInputStream

/**
 * Signs that the box itself was struggling while a film played: the kernel's memory-reclaim counters from
 * /proc/vmstat and, where the kernel offers it, pressure stall information from /proc/pressure. None of it names
 * another app; it says whether memory or CPU was short at that moment. Every read is optional and cheap.
 */
internal object SystemPressure {
    const val HELD_UP_MS = 1_500L
    const val LONG_GC_MS = 800L
    const val RECLAIM_LINE_EVERY_MS = 10_000L
    private const val MAJOR_FAULTS_NOTABLE = 200L
    private const val SWAP_IN_NOTABLE = 256L

    const val KSWAPD_SCAN = 0
    const val DIRECT_SCAN = 1
    const val SWAP_IN = 2
    const val SWAP_OUT = 3
    const val ALLOC_STALL = 4
    const val MAJOR_FAULTS = 5
    const val COUNTERS = 6

    private val prefixes = arrayOf("pgscan_kswapd", "pgscan_direct", "pswpin", "pswpout", "allocstall", "pgmajfault")

    /** Sums every vmstat line that starts with a counter's name (older kernels split them by zone); -1 when missing. */
    fun parseVmstat(text: String, out: LongArray): Boolean {
        out.fill(-1L)
        var any = false
        for (line in text.lineSequence()) {
            val space = line.indexOf(' ')
            if (space <= 0) continue
            val name = line.substring(0, space)
            if (name.endsWith("_throttle")) continue
            val index = prefixes.indexOfFirst { name == it || name.startsWith(it + "_") }
            if (index < 0) continue
            val value = line.substring(space + 1).trim().toLongOrNull() ?: continue
            out[index] = (if (out[index] < 0L) 0L else out[index]) + value
            any = true
        }
        return any
    }

    /** Per-counter growth from [before] to [after]; -1 where either side is missing or the counter went back. */
    fun deltas(before: LongArray, after: LongArray): LongArray = LongArray(COUNTERS) { i ->
        val a = before[i]
        val b = after[i]
        if (a < 0L || b < 0L || b < a) -1L else b - a
    }

    /** True when the kernel had to free memory the hard way, or paged a lot back in, in that time. */
    fun reclaimNotable(delta: LongArray): Boolean =
        delta[DIRECT_SCAN] > 0L || delta[ALLOC_STALL] > 0L ||
            delta[SWAP_IN] >= SWAP_IN_NOTABLE || delta[MAJOR_FAULTS] >= MAJOR_FAULTS_NOTABLE

    fun reclaimText(delta: LongArray): String {
        val parts = ArrayList<String>(COUNTERS)
        fun add(label: String, index: Int) {
            if (delta[index] >= 0L) parts += "$label=${delta[index]}"
        }
        add("kswapdScan", KSWAPD_SCAN)
        add("directScan", DIRECT_SCAN)
        add("allocStall", ALLOC_STALL)
        add("swapIn", SWAP_IN)
        add("swapOut", SWAP_OUT)
        add("majorFaults", MAJOR_FAULTS)
        return if (parts.isEmpty()) "reclaim=unknown" else parts.joinToString(" ")
    }

    fun heldUp(gapMs: Long, playingBefore: Boolean, playingNow: Boolean): Boolean =
        gapMs >= HELD_UP_MS && playingBefore && playingNow

    /** Average length of the collections that ran between two samples, or -1 when none ran or it is unknown. */
    fun averageGcMs(countBefore: Int, countNow: Int, msBefore: Int, msNow: Int): Long {
        if (countBefore < 0 || countNow <= countBefore || msBefore < 0 || msNow < msBefore) return -1L
        return (msNow - msBefore).toLong() / (countNow - countBefore)
    }

    /** "some:1.20/full:0.30" from a /proc/pressure file (avg10 values); null when the file has none. */
    fun parsePressure(text: String): String? {
        var some: String? = null
        var full: String? = null
        for (line in text.lineSequence()) {
            val avg = line.split(' ').firstOrNull { it.startsWith("avg10=") }?.removePrefix("avg10=") ?: continue
            when {
                line.startsWith("some") -> some = avg
                line.startsWith("full") -> full = avg
            }
        }
        if (some == null && full == null) return null
        return listOfNotNull(some?.let { "some:$it" }, full?.let { "full:$it" }).joinToString("/")
    }

    fun heldUpLine(gapMs: Long, cpuTenths: Int, gcMs: Int, gcBlockingMs: Int, reclaim: String, psiMemory: String?, psiCpu: String?): String {
        val cpu = if (cpuTenths >= 0) " cpu=${cpuTenths / 10}.${cpuTenths % 10}%" else ""
        val gc = if (gcMs >= 0) " gcMs=$gcMs" else ""
        val blocking = if (gcBlockingMs >= 0) " gcBlockingMs=$gcBlockingMs" else ""
        val memory = psiMemory?.let { " psiMem=$it" }.orEmpty()
        val cpuPressure = psiCpu?.let { " psiCpu=$it" }.orEmpty()
        return "gapMs=$gapMs$cpu$gc$blocking $reclaim$memory$cpuPressure"
    }

    fun readText(path: String, buffer: ByteArray): String? = try {
        FileInputStream(path).use { stream ->
            var total = 0
            while (total < buffer.size) {
                val read = stream.read(buffer, total, buffer.size - total)
                if (read <= 0) break
                total += read
            }
            if (total <= 0) null else String(buffer, 0, total, Charsets.US_ASCII)
        }
    } catch (_: Exception) {
        null
    }
}

/**
 * How long the screen's thread was held up between two progress ticks of a playing film. The ticks stop while the film
 * is paused and between two films, so both have to be told with [forget].
 */
internal class ScreenTickGap {
    @Volatile private var lastAtMs = 0L
    @Volatile private var lastPlaying = false

    /** The hold-up that ended with this tick, 0 for none. */
    fun note(nowMs: Long, playing: Boolean): Long {
        val gap = if (lastAtMs > 0L) nowMs - lastAtMs else 0L
        val held = SystemPressure.heldUp(gap, lastPlaying, playing)
        lastAtMs = nowMs
        lastPlaying = playing
        return if (held) gap else 0L
    }

    fun forget() {
        lastAtMs = 0L
    }
}
