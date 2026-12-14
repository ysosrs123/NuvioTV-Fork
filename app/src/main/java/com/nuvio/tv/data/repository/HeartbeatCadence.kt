package com.nuvio.tv.data.repository

/**
 * The costly readings of the once-a-minute snapshot (the memory map file, the per-process memory breakdown) are
 * repeated only when they can have changed: after a few minutes, after a big move in the figure they follow, or when
 * Android has just warned about memory. In between, the last reading is written again with its age.
 */
internal object HeartbeatCadence {
    const val MAX_AGE_MS = 3L * 60 * 1000
    const val SHOW_AGE_FROM_MS = 90_000L

    fun due(lastAtMs: Long?, lastMark: Long, mark: Long, nowMs: Long, force: Boolean, moveMb: Long): Boolean =
        force || lastAtMs == null || nowMs - lastAtMs >= MAX_AGE_MS || Math.abs(mark - lastMark) >= moveMb

    fun withAge(line: String, ageMs: Long): String =
        if (ageMs < SHOW_AGE_FROM_MS) line else "$line (read ${ageMs / 1000} s ago)"
}
