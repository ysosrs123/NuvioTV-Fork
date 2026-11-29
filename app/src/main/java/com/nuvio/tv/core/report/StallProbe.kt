package com.nuvio.tv.core.report

import java.util.concurrent.atomic.AtomicLong

/**
 * Asks a player thread for a sign of life every [askEveryMs]. When one question stays unanswered for [stallMs],
 * [tick] says so once, so the caller can write down where the thread stood. A handful per [windowMs] at most, so
 * stalls while a film starts do not use up the lines for one an hour in.
 * Asked every 250 ms with a 500 ms mark, a stall is always caught from about 0.75 s and sometimes from 0.5 s.
 */
internal class StallProbe(
    private val stallMs: Long = STALL_MS,
    private val gapMs: Long = GAP_MS,
    private val maxPerWindow: Int = MAX_PER_WINDOW,
    private val askEveryMs: Long = ASK_EVERY_MS,
    private val windowMs: Long = WINDOW_MS
) {
    /** How long the thread had not answered, and how much of that time the whole process stood still for a collection. */
    data class Stall(val waitedMs: Long, val blockingGcMs: Long)

    private val askedAt = AtomicLong(0L)
    private var askedGcMs = -1L
    private var lastTickAt = 0L
    private var reported = false
    private var lastReportAt = 0L
    private var count = 0
    private var windowAt = 0L
    private var owner: Any? = null

    /** A new player: its count starts again and an unanswered question to the old one is dropped. */
    fun follow(player: Any?) {
        if (owner == player) return
        owner = player
        askedAt.set(0L)
        reported = false
        count = 0
        windowAt = 0L
        lastReportAt = 0L
    }

    /** [blockingGcMs] is the process's running total of time stopped for collections, or -1 when unknown. */
    fun tick(nowMs: Long, blockingGcMs: Long, ask: (Runnable) -> Boolean): Stall? {
        if (lastTickAt != 0L && nowMs - lastTickAt < askEveryMs) return null
        lastTickAt = nowMs
        val sent = askedAt.get()
        if (sent == 0L) {
            val at = nowMs.coerceAtLeast(1L)
            askedAt.set(at)
            askedGcMs = blockingGcMs
            reported = false
            if (!ask(Runnable { askedAt.compareAndSet(at, 0L) })) askedAt.set(0L)
            return null
        }
        val waited = nowMs - sent
        if (waited < stallMs || reported) return null
        if (windowAt != 0L && nowMs - windowAt >= windowMs) count = 0
        if (count >= maxPerWindow) return null
        if (lastReportAt != 0L && nowMs - lastReportAt < gapMs) return null
        reported = true
        lastReportAt = nowMs
        if (count == 0) windowAt = nowMs
        count++
        val gc = if (askedGcMs >= 0 && blockingGcMs >= askedGcMs) blockingGcMs - askedGcMs else -1L
        return Stall(waited, gc)
    }

    companion object {
        const val STALL_MS = 500L
        const val GAP_MS = 20_000L
        const val MAX_PER_WINDOW = 5
        const val WINDOW_MS = 10L * 60 * 1000
        const val ASK_EVERY_MS = 250L
    }
}

/** Where a stuck thread stood, as class#method(line) with # for the dots so the report's host rule leaves them alone. */
internal object StallStackLine {
    const val PLAYBACK_FRAMES = 6
    const val OTHER_FRAMES = 4

    /** Recorder lines stop at 300 characters: whole frames only, as many as fit beside the line's start. */
    const val FRAMES_MAX_CHARS = 200

    fun frames(stack: Array<StackTraceElement>?, max: Int): String {
        val out = StringBuilder()
        for (frame in stack.orEmpty().take(max)) {
            val text = "${frame.className.replace('.', '#')}#${frame.methodName}(${frame.lineNumber})"
            val next = if (out.isEmpty()) text else " < $text"
            if (out.isNotEmpty() && out.length + next.length > FRAMES_MAX_CHARS) break
            out.append(next)
        }
        return out.toString().ifEmpty { "unknown" }
    }

    /**
     * [state] is what the player was doing (for example `buffering first_frame=no`); [blockingGcMs] above zero means
     * the whole process was stopped for that long, so the stack shows where the thread waited, not what held it.
     */
    fun line(thread: String, stall: StallProbe.Stall, state: String, stack: Array<StackTraceElement>?, max: Int): String =
        "stall_stack thread=$thread waitedMs=${stall.waitedMs} gcMs=${stall.blockingGcMs} $state at=${frames(stack, max)}"

    /** The fixed label a thread goes by in reports; null for threads that are not looked at. */
    fun labelOf(threadName: String): String? = when {
        threadName.startsWith("ExoPlayer:Loader") -> "loading"
        threadName == "mpv-worker" -> "mpv-worker"
        else -> null
    }
}
