package com.nuvio.tv.ui.screens.player

/**
 * What the start-up check found when it gave up, for the report. A thread that did not answer is written with the
 * frames it was standing in, as class#method(line) with # for the dots so the report's host rule leaves them alone.
 * The line stays inside the recorder's cut: the frame it stands in comes first, then the app and player frames
 * below it, and frames of the system in between are left out before those are.
 */
internal object StuckThreadNote {
    fun line(reason: String, threadAnswers: Boolean, stack: Array<StackTraceElement>?, maxChars: Int = MAX_CHARS): String {
        if (threadAnswers) return "startup_check reason=$reason thread=answers"
        return framesLine("startup_check reason=$reason thread=stuck at=", stack, maxChars)
    }

    /** While the check waits for a first frame: where the reading thread and the playback thread stand. */
    fun extendLine(
        elapsedMs: Long,
        bytesSinceLastCheck: Long,
        thread: String,
        stack: Array<StackTraceElement>?,
        maxChars: Int = MAX_CHARS
    ): String = framesLine(
        "startup_check extend s=${elapsedMs / 1000} read=+${bytesSinceLastCheck / 1024}KB thread=$thread at=",
        stack,
        maxChars
    )

    fun loaderThreads(all: Map<Thread, Array<StackTraceElement>>): List<Array<StackTraceElement>> =
        all.entries.filter { it.key.name.startsWith(LOADER_PREFIX) }.sortedBy { it.key.name }.take(MAX_LOADERS).map { it.value }

    private fun framesLine(head: String, stack: Array<StackTraceElement>?, maxChars: Int): String {
        val frames = stack.orEmpty().take(MAX_SCANNED_FRAMES)
        if (frames.isEmpty()) return head + "unknown"
        val chosen = mutableListOf(0)
        val order = frames.indices.drop(1).sortedBy { if (isSystemFrame(frames[it])) 1 else 0 }
        for (index in order) {
            if (chosen.size >= MAX_FRAMES) break
            val trial = (chosen + index).sorted()
            if (render(head, frames, trial).length <= maxChars) chosen += index
        }
        return render(head, frames, chosen.sorted()).take(maxChars)
    }

    private fun render(head: String, frames: List<StackTraceElement>, indices: List<Int>): String =
        head + indices.joinToString(" < ") { index ->
            val frame = frames[index]
            "${frame.className.replace('.', '#')}#${frame.methodName}(${frame.lineNumber})"
        }

    private fun isSystemFrame(frame: StackTraceElement): Boolean =
        SYSTEM_PREFIXES.any { frame.className.startsWith(it) }

    const val MAX_CHARS = 240
    private const val LOADER_PREFIX = "ExoPlayer:Loader"
    private const val MAX_LOADERS = 2
    private const val MAX_FRAMES = 6
    private const val MAX_SCANNED_FRAMES = 12
    private val SYSTEM_PREFIXES = listOf("android.", "java.", "javax.", "kotlin.", "dalvik.", "libcore.", "sun.")
}
