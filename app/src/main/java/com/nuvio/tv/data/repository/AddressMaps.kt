package com.nuvio.tv.data.repository

import java.io.File

/**
 * 32-bit processes: how many memory maps there are and the largest unmapped gap. A thread start needs one free gap
 * of about 1 MB, so it can fail long before the address space adds up to its limit.
 */
internal object AddressMaps {
    data class Facts(val maps: Int, val largestGapMb: Long)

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

/** One shared reading of the address space for the snapshot and the trim check, with the map file read sparingly. */
internal object AddressSpaceSample {
    const val SHARE_MS = 5_000L
    const val GROWTH_MB = 32L

    class Reading(
        val usedMb: Long,
        val readAtMs: Long,
        val facts: AddressMaps.Facts?,
        val kinds: String?,
        val mapsAtMs: Long,
        val mapsUsedMb: Long,
        val kindsWanted: Boolean = kinds != null,
    )

    private var last: Reading? = null

    @Synchronized
    fun read(nowMs: Long, force: Boolean = false): Reading? {
        val prev = last
        if (!force && prev != null && nowMs - prev.readAtMs < SHARE_MS) return prev
        val usedMb = runCatching {
            File("/proc/self/status").useLines { lines ->
                lines.firstOrNull { it.startsWith("VmSize:") }?.filter(Char::isDigit)?.toLongOrNull()?.div(1024)
            }
        }.getOrNull() ?: return null
        val limitMb = runCatching { com.nuvio.tv.core.player.BufferSizing.addressSpaceLimit32BitMb }.getOrDefault(0L)
        val wantKinds = AddressSpaceKinds.worthReading(usedMb, limitMb)
        val mapsDue = HeartbeatCadence.due(prev?.mapsAtMs, prev?.mapsUsedMb ?: 0L, usedMb, nowMs, force, GROWTH_MB) ||
            (wantKinds && prev?.kindsWanted == false)
        val fresh = if (mapsDue) readMaps(wantKinds) else null
        val next = if (fresh != null) {
            Reading(usedMb, nowMs, fresh.first, fresh.second, nowMs, usedMb, wantKinds)
        } else {
            Reading(
                usedMb, nowMs, prev?.facts, prev?.kinds.takeIf { wantKinds },
                prev?.mapsAtMs ?: nowMs, prev?.mapsUsedMb ?: usedMb, prev?.kindsWanted ?: false
            )
        }
        last = next
        return next
    }

    private fun readMaps(wantKinds: Boolean): Pair<AddressMaps.Facts?, String?>? = runCatching {
        if (wantKinds) {
            val lines = File("/proc/self/maps").readLines()
            AddressMaps.facts(lines.asSequence()) to AddressSpaceKinds.line(lines.asSequence())
        } else {
            File("/proc/self/maps").useLines { AddressMaps.facts(it) } to null
        }
    }.getOrNull()

    fun mapsLine(reading: Reading?, nowMs: Long): String? = reading?.facts?.let {
        HeartbeatCadence.withAge("Address maps: ${it.maps}, largest gap ${it.largestGapMb} MB", nowMs - reading.mapsAtMs)
    }

    fun kindsLine(reading: Reading?, nowMs: Long): String? = reading?.kinds?.let {
        HeartbeatCadence.withAge(it, nowMs - reading.mapsAtMs)
    }
}
