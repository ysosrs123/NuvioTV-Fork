package com.nuvio.tv.core.atmosphere.sound

/**
 * Decoded one-shots kept for the next time they are picked, least recently played out first. Room is made before
 * a file is decoded, so the cache and the new sound together stay inside [capBytes].
 */
class AtmosPcmCache(capBytes: Long) {
    private val kept = LinkedHashMap<String, AtmosPcm>(16, 0.75f, true)

    /** Lowering it lets go of the oldest sounds at once. */
    var capBytes: Long = capBytes
        @Synchronized get
        @Synchronized set(value) {
            field = value
            makeRoom(0L)
        }

    val bytes: Long @Synchronized get() = kept.values.sumOf { size(it) }
    val files: Set<String> @Synchronized get() = kept.keys.toSet()

    @Synchronized
    fun get(file: String): AtmosPcm? = kept[file]

    @Synchronized
    fun makeRoom(bytes: Long) {
        var used = kept.values.sumOf { size(it) }
        val oldest = kept.entries.iterator()
        while (used + bytes > capBytes && oldest.hasNext()) {
            used -= size(oldest.next().value)
            oldest.remove()
        }
    }

    @Synchronized
    fun put(file: String, pcm: AtmosPcm) {
        val bytes = size(pcm)
        if (bytes > capBytes) return
        kept.remove(file)
        makeRoom(bytes)
        kept[file] = pcm
    }

    @Synchronized
    fun clear() {
        kept.clear()
    }

    private fun size(pcm: AtmosPcm): Long = pcm.frames * 4L
}
