package com.nuvio.tv.data.repository

import java.io.File

/**
 * 32-bit processes: how many memory maps there are and the largest unmapped gap. A thread start needs one free gap
 * of about 1 MB, so it can fail long before the address space adds up to its limit.
 */
internal object AddressMaps {
    data class Facts(val maps: Int, val largestGapMb: Long)

    fun line(): String? {
        if (android.os.Process.is64Bit()) return null
        val facts = runCatching { File("/proc/self/maps").useLines { facts(it) } }.getOrNull() ?: return null
        return "Address maps: ${facts.maps}, largest gap ${facts.largestGapMb} MB"
    }

    /** [lines] in the kernel's order, lowest address first. Gaps are counted between maps only. */
    fun facts(lines: Sequence<String>): Facts? {
        var count = 0
        var lastEnd = -1L
        var largest = 0L
        for (line in lines) {
            val range = line.substringBefore(' ')
            val start = range.substringBefore('-').toLongOrNull(16) ?: continue
            val end = range.substringAfter('-', "").toLongOrNull(16) ?: continue
            count++
            if (lastEnd >= 0L && start > lastEnd) largest = maxOf(largest, start - lastEnd)
            lastEnd = maxOf(lastEnd, end)
        }
        return if (count == 0) null else Facts(count, largest / (1024L * 1024L))
    }
}
