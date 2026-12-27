package com.nuvio.tv.data.repository

/**
 * The costly readings of the once-a-minute snapshot (the memory map file, the per-process memory breakdown) are
 * repeated only when they can have changed: after a few minutes, after a big move in the figure they follow, or when
 * Android has just warned about memory. In between, the last reading is written again with its age.
 */
internal object HeartbeatCadence {
    const val MAX_AGE_MS = 3L * 60 * 1000
    const val MAX_AGE_PLAYING_MS = 10L * 60 * 1000
    const val SHOW_AGE_FROM_MS = 90_000L

    fun due(lastAtMs: Long?, lastMark: Long, mark: Long, nowMs: Long, force: Boolean, moveMb: Long): Boolean =
        force || lastAtMs == null || nowMs - lastAtMs >= MAX_AGE_MS || Math.abs(mark - lastMark) >= moveMb

    /**
     * [due] while a film plays: the readings take the CPU it needs, so a quiet film gets one every ten minutes, and
     * one three minutes after the last when the figure moved or Android [warned] about memory since then.
     */
    fun dueWhilePlaying(
        lastAtMs: Long?, lastMark: Long, mark: Long, nowMs: Long, force: Boolean, moveMb: Long, warned: Boolean
    ): Boolean {
        if (force || lastAtMs == null) return true
        val age = nowMs - lastAtMs
        return age >= MAX_AGE_PLAYING_MS || age >= MAX_AGE_MS && (warned || Math.abs(mark - lastMark) >= moveMb)
    }

    fun withAge(line: String, ageMs: Long): String =
        if (ageMs < SHOW_AGE_FROM_MS) line else "$line (read ${ageMs / 1000} s ago)"
}

/** What a walk over the open files found: walked anew at every snapshot, but while a film plays only when it is due. */
internal class OpenFilesReading(private val read: (playing: Boolean) -> List<String>) {
    private var lines: List<String> = emptyList()
    private var atMs: Long? = null
    private var nativeMb = 0L

    fun lines(playing: Boolean, nowMs: Long, nativeNowMb: Long, force: Boolean, moveMb: Long, lastWarningMs: Long): List<String> {
        val last = atMs
        if (!playing || HeartbeatCadence.dueWhilePlaying(last, nativeMb, nativeNowMb, nowMs, force, moveMb, warned = last != null && lastWarningMs > last)) {
            lines = read(playing)
            nativeMb = nativeNowMb
            atMs = nowMs.takeIf { playing }
        }
        return lines.map { HeartbeatCadence.withAge(it, nowMs - (atMs ?: nowMs)) }
    }
}
