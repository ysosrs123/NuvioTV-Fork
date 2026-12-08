package com.nuvio.tv.data.repository

/**
 * What the screen thread stands on at a freeze, and the other busy threads that may hold what it waits for. Android
 * names no lock owner, so the lines give the screen thread's state and the top frames of Arc's own, coroutine, OkHttp
 * and DataStore threads that are running or blocked.
 */
internal object ArcStuckWaits {
    data class Sample(val name: String, val state: Thread.State, val frames: List<StackTraceElement>)

    const val MAX_THREADS = 6
    const val MAX_FRAMES = 8
    const val MAX_CHARS = 3_000
    const val HEADER = "--- Threads that may hold it ---"

    private val WATCHED_PREFIXES = listOf("com.nuvio.", "kotlinx.coroutines.", "okhttp3.", "androidx.datastore.")
    private val WAIT_FRAMES = listOf(
        "java.lang.Object.wait",
        "java.lang.Thread.sleep",
        "java.lang.Thread.parkFor",
        "sun.misc.Unsafe.park",
        "jdk.internal.misc.Unsafe.park",
        "java.util.concurrent.locks.",
        "kotlinx.coroutines.internal.ThreadSafeHeap",
    )

    fun mainLine(state: Thread.State, frames: List<StackTraceElement>): String {
        val waits = when (state) {
            Thread.State.BLOCKED -> frames.firstOrNull()?.let { " waits for a lock in ${it.short()}" }
            Thread.State.WAITING, Thread.State.TIMED_WAITING ->
                frames.firstOrNull { frame -> WAIT_FRAMES.none { "${frame.className}.${frame.methodName}".startsWith(it) } }
                    ?.let { " waits in ${it.short()}" }
            else -> null
        }
        return "screen thread state=$state${waits.orEmpty()}"
    }

    /** ART's running garbage collection totals; -1 where the box does not report one. */
    data class Gc(val count: Long, val timeMs: Long, val blockingCount: Long, val blockingTimeMs: Long) {
        companion object {
            fun read(stat: (String) -> String?): Gc {
                fun value(name: String) = runCatching { stat(name)?.toLongOrNull() }.getOrNull() ?: -1L
                return Gc(
                    value("art.gc.gc-count"),
                    value("art.gc.gc-time"),
                    value("art.gc.blocking-gc-count"),
                    value("art.gc.blocking-gc-time")
                )
            }
        }
    }

    /**
     * Garbage collection since the screen thread was last seen answering, and the Java heap now. A screen thread that
     * waits for a collection shows whatever small step it was on, so without this line such a freeze reads as that step.
     */
    fun gcLine(before: Gc?, now: Gc, heapUsedMb: Long, heapMaxMb: Long): String? {
        val heap = if (heapUsedMb >= 0 && heapMaxMb > 0) "java heap $heapUsedMb of $heapMaxMb MB" else null
        val gc = if (before != null && before.count >= 0 && now.count >= before.count && before.timeMs >= 0 && now.timeMs >= 0) {
            val runs = now.count - before.count
            val ms = (now.timeMs - before.timeMs).coerceAtLeast(0)
            val blocking = if (before.blockingCount >= 0 && now.blockingCount >= before.blockingCount &&
                before.blockingTimeMs >= 0 && now.blockingTimeMs >= 0
            ) {
                ", ${now.blockingCount - before.blockingCount} blocking ${(now.blockingTimeMs - before.blockingTimeMs).coerceAtLeast(0)} ms"
            } else {
                ""
            }
            "garbage collection while stuck: $runs runs, $ms ms$blocking"
        } else {
            null
        }
        return listOfNotNull(gc, heap).takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    fun chosen(samples: List<Sample>, skip: Set<String>): List<Sample> =
        samples.asSequence()
            .filter { it.name !in skip }
            .filter { it.state == Thread.State.RUNNABLE || it.state == Thread.State.BLOCKED }
            .mapNotNull { sample ->
                val depth = sample.frames.take(MAX_FRAMES).indexOfFirst(::isWatched)
                if (depth < 0) null else sample to depth
            }
            .sortedWith(
                compareBy<Pair<Sample, Int>>({ if (it.first.state == Thread.State.BLOCKED) 0 else 1 }, { it.second }, { it.first.name })
            )
            .take(MAX_THREADS)
            .map { it.first }
            .toList()

    fun lines(samples: List<Sample>, maxChars: Int = MAX_CHARS): List<String> {
        val out = ArrayList<String>()
        var used = 0
        fun fits(line: String) = used + line.length + 1 <= maxChars
        for (sample in samples) {
            val head = "\"${safeName(sample.name)}\" ${sample.state}"
            val frames = sample.frames.take(MAX_FRAMES).map { "  at $it" }
            if (frames.isEmpty() || used + head.length + frames[0].length + 2 > maxChars) break
            out += head
            used += head.length + 1
            for (frame in frames) {
                if (!fits(frame)) break
                out += frame
                used += frame.length + 1
            }
        }
        return out
    }

    /** OkHttp names a thread after the call it runs, link and all; only the words before the link stay. */
    fun safeName(name: String): String =
        name.split(' ').takeWhile { "://" !in it && '/' !in it && '@' !in it }.joinToString(" ").take(60).ifBlank { "thread" }

    private fun isWatched(frame: StackTraceElement): Boolean = WATCHED_PREFIXES.any { frame.className.startsWith(it) }

    private fun StackTraceElement.short(): String = "$className.$methodName(${fileName ?: "?"}:$lineNumber)"
}
