package com.nuvio.tv.core.usenet

/**
 * The memory the Usenet engine may still take after the player is built: what it holds now is already gone from the
 * box's free memory, what it can still grow into up to its limit is not.
 */
internal object UsenetEngineMemory {
    /** The kernel's name for the engine binary: its file name cut to 15 characters. */
    const val PROCESS_NAME = "libnuvio_usenet"

    /** VmRSS of a /proc/<pid>/status text in kB, or null when the line is missing or not in kB. */
    fun parseVmRssKb(status: String): Long? {
        val parts = statusField(status, "VmRSS")?.split(WHITESPACE) ?: return null
        val unit = parts.getOrNull(1)
        if (unit != null && !unit.equals("kB", ignoreCase = true)) return null
        return parts[0].toLongOrNull()?.takeIf { it >= 0L }
    }

    /** Whether a /proc/<pid>/status text is a live engine started by the process [parentPid]. */
    fun isEngineChild(status: String, parentPid: Int): Boolean =
        statusField(status, "Name")?.startsWith(PROCESS_NAME) == true &&
            statusField(status, "PPid")?.toIntOrNull() == parentPid &&
            statusField(status, "State")?.startsWith("Z") == false

    /**
     * MB kept outside the player's budget for the engine: nothing for any other stream, the whole [limitMb] while
     * [residentKb] is unknown, otherwise what is left of the limit, never below zero.
     */
    fun outsideBudgetMb(usenetSession: Boolean, limitMb: Int, residentKb: Long?): Int {
        if (!usenetSession || limitMb <= 0) return 0
        if (residentKb == null || residentKb < 0L) return limitMb
        return (limitMb - residentKb / 1024L).coerceIn(0L, limitMb.toLong()).toInt()
    }

    /** One reading for a stream the engine serves: its limit and what it held when last read (null when unknown). */
    data class Kept(val limitMb: Int, val residentKb: Long?) {
        val mb: Int get() = outsideBudgetMb(usenetSession = true, limitMb = limitMb, residentKb = residentKb)

        fun describe(): String = "usenet=limit$limitMb rss${residentKb?.let { it / 1024L } ?: "?"} keep$mb"
    }

    private fun statusField(status: String, key: String): String? {
        val prefix = "$key:"
        return status.lineSequence().firstOrNull { it.startsWith(prefix) }
            ?.substring(prefix.length)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private val WHITESPACE = Regex("\\s+")
}
