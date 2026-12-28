package com.nuvio.tv.core.aitranslate

/** One English line of the subtitle, by the time it first shows. */
data class SourceLine(val startMs: Long, val key: String)

/** [startMs] is when the first line shows, null for a batch from the part already passed. */
data class TranslateBatch(val keys: List<String>, val context: List<String>, val startMs: Long? = null)

/**
 * Picks the next lines to send: those just before and after the play position first, so lines show
 * within seconds, then onwards through the film, and the part already passed last.
 */
internal object TranslationPlanner {
    const val BATCH = 50
    const val FIRST_BATCH = 20
    const val CONTEXT = 5
    private const val LEAD_IN = 2
    const val GATHER = 20
    const val NEEDED_SOON_MS = 20_000L

    /** [lines] in time order; keys may repeat. [skip] holds lines that are done or given up on. */
    fun next(lines: List<SourceLine>, positionMs: Long, skip: (String) -> Boolean, size: Int = BATCH): TranslateBatch? {
        if (lines.isEmpty()) return null
        val unique = ArrayList<SourceLine>(lines.size)
        val seen = HashSet<String>(lines.size * 2)
        for (line in lines) if (seen.add(line.key)) unique += line
        val here = unique.indexOfFirst { it.startMs >= positionMs }.let { if (it < 0) unique.size else it }
        val from = (here - LEAD_IN).coerceAtLeast(0)
        val ahead = (from until unique.size).firstOrNull { !skip(unique[it].key) }
        val keys = ArrayList<String>(size)
        val start: Int
        if (ahead != null) {
            start = ahead
            var i = ahead
            while (i < unique.size && keys.size < size) {
                if (!skip(unique[i].key)) keys += unique[i].key
                i++
            }
        } else {
            val behind = (from - 1 downTo 0).firstOrNull { !skip(unique[it].key) } ?: return null
            var i = behind
            while (i >= 0 && keys.size < size) {
                if (!skip(unique[i].key)) keys += unique[i].key
                i--
            }
            keys.reverse()
            start = unique.indexOfFirst { it.key == keys.first() }
        }
        val context = unique.subList((start - CONTEXT).coerceAtLeast(0), start).map { TranslationMemory.promptText(it.key) }
        return TranslateBatch(keys, context, unique[start].startMs.takeIf { ahead != null })
    }

    /**
     * Whether a short batch can wait for more lines. A track inside the file hands over its lines one by one as the
     * player reads ahead, and a request for each would pass a free key's limit per minute.
     */
    fun canGather(batch: TranslateBatch, positionMs: Long): Boolean =
        batch.keys.size < GATHER && batch.startMs != null && batch.startMs - positionMs > NEEDED_SOON_MS
}
