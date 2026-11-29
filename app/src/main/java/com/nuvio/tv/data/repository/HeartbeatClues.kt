package com.nuvio.tv.data.repository

/**
 * What a 32-bit process's address space is made of, by kind of mapping, for the snapshot of a box near its limit.
 * Only kinds and sizes: no file or library names.
 */
internal object AddressSpaceKinds {
    /** Read only when this much of the 32-bit limit is used: the maps file is long and the answer matters only then. */
    const val READ_FROM_PERCENT = 75
    private const val KINDS_SHOWN = 8
    private val COUNTED = setOf("shared memory", "stacks")

    fun worthReading(usedMb: Long, limitMb: Long): Boolean =
        limitMb > 0 && usedMb * 100 >= limitMb * READ_FROM_PERCENT

    internal fun kindOf(mapping: String): String = kindOfPath(mapping.removeSuffix(" (deleted)"))

    private fun kindOfPath(path: String): String = when {
        path.contains("dalvik-") -> "java"
        path.startsWith("[anon:libc_malloc") || path.startsWith("[anon:scudo") || path.startsWith("[anon:jemalloc") -> "malloc"
        path.startsWith("[anon:stack_and_tls") || path.startsWith("[stack") || path.startsWith("[anon:thread signal stack") -> "stacks"
        path.startsWith("/dev/ashmem") || path.startsWith("/memfd:") || path.startsWith("memfd:") -> "shared memory"
        path.contains("dmabuf") || path.startsWith("/dev/kgsl") || path.startsWith("/dev/mali") ||
            path.startsWith("/dev/dri") || path.startsWith("/dev/ion") -> "graphics"
        path.endsWith(".so") -> "libraries"
        path.endsWith(".apk") || path.endsWith(".odex") || path.endsWith(".vdex") || path.endsWith(".oat") ||
            path.endsWith(".art") || path.endsWith(".dex") || path.endsWith(".jar") -> "code"
        path.startsWith("/") -> "files"
        else -> "anonymous"
    }

    /** One line from /proc/self/maps lines; null when nothing could be read. */
    fun line(maps: Sequence<String>): String? {
        val bytes = LinkedHashMap<String, Long>()
        val counts = HashMap<String, Int>()
        for (entry in maps) {
            val range = entry.substringBefore(' ')
            val dash = range.indexOf('-')
            if (dash <= 0) continue
            val start = range.substring(0, dash).toLongOrNull(16) ?: continue
            val end = range.substring(dash + 1).toLongOrNull(16) ?: continue
            if (end <= start) continue
            val path = pathOf(entry)
            val kind = kindOf(path)
            bytes[kind] = (bytes[kind] ?: 0L) + (end - start)
            counts[kind] = (counts[kind] ?: 0) + 1
        }
        if (bytes.isEmpty()) return null
        return "Address space by kind: " + bytes.entries.sortedByDescending { it.value }.take(KINDS_SHOWN)
            .joinToString(", ") { (kind, size) ->
                "$kind ${size shr 20} MB" + if (kind in COUNTED) " (${counts[kind]})" else ""
            }
    }

    /** The sixth field onwards; empty for a mapping with no name. */
    private fun pathOf(entry: String): String {
        var fields = 0
        var i = 0
        while (i < entry.length && fields < 5) {
            while (i < entry.length && entry[i] != ' ') i++
            while (i < entry.length && entry[i] == ' ') i++
            fields++
        }
        return if (i >= entry.length) "" else entry.substring(i).trim()
    }
}

/**
 * Whether a run's snapshot is worth keeping when the next run starts. A run that never came to the front (a
 * background job) is replaced in place, so it cannot push an earlier run that ended badly out of the three files.
 */
internal object RunFront {
    const val PREFIX = "Front this run: "

    fun line(seenInFront: Boolean): String = PREFIX + if (seenInFront) "yes" else "no"

    /**
     * True when the file holds a full snapshot of a run that never came to the front. Early snapshots never say "no",
     * and files written before this line existed shift as before.
     */
    fun replaceInPlace(lines: List<String>?): Boolean =
        lines?.any { it == PREFIX + "no" } == true
}
