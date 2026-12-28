package com.nuvio.tv.ui.screens.player

import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Arc's own named steps of one film start, timed from the click, kept in a small ring. A start that took long or
 * failed writes them as one START_STEPS line, so a silent gap in the player's own lines shows what Arc was doing.
 */
internal class StartStepTrace(
    val t0Ms: Long,
    val clickMs: Long?,
    val openedAtMs: Long,
    private val capacity: Int = CAPACITY
) {
    data class Entry(val name: String, val beginMs: Long, val endMs: Long = OPEN)

    private val entries = ArrayDeque<Entry>()
    var dropped = 0
        private set

    fun entries(): List<Entry> = entries.toList()

    fun begin(name: String, nowMs: Long) = add(Entry(name, nowMs - t0Ms))

    fun end(name: String, nowMs: Long) {
        val index = entries.indexOfLast { it.name == name && it.endMs == OPEN }
        if (index >= 0) entries[index] = entries[index].copy(endMs = nowMs - t0Ms)
    }

    fun lastStep(): String? {
        val named = entries.filter { it.name != STALL }
        return (named.lastOrNull { it.endMs == OPEN } ?: named.lastOrNull())?.name
    }

    /** How long [name] has been going at [nowMs], or took if it ended; null when it never began. */
    fun lengthOf(name: String, nowMs: Long): Long? =
        entries.lastOrNull { it.name == name }?.let { (if (it.endMs == OPEN) nowMs - t0Ms else it.endMs) - it.beginMs }

    fun stall(fromMs: Long, toMs: Long) = add(Entry(STALL, fromMs - t0Ms, toMs - t0Ms))

    private fun add(entry: Entry) {
        entries.addLast(entry)
        while (entries.size > capacity) {
            entries.removeFirst()
            dropped++
        }
    }

    fun line(outcome: String, nowMs: Long): String = buildString {
        append("START_STEPS: outcome=").append(outcome)
        append(" totalMs=").append(nowMs - t0Ms)
        append(" from=").append(if (clickMs != null && clickMs == t0Ms) "click" else "start")
        append(" steps=[")
        entries.forEachIndexed { index, entry ->
            if (index > 0) append(", ")
            append(entry.name).append(' ').append(entry.beginMs).append('-')
            append(if (entry.endMs == OPEN) "open" else entry.endMs.toString())
        }
        append(']')
        if (dropped > 0) append(" dropped=").append(dropped)
    }

    companion object {
        const val CAPACITY = 40
        const val OPEN = -1L
        const val STALL = "screen_stall"
        /** From the old episode's last picture to the new one's first. */
        const val NO_PICTURE = "no_picture"
        const val SLOW_MS = 8_000L
        const val KEEP_WITHIN_MS = 60_000L
        const val CLICK_WITHIN_MS = 120_000L

        fun worthWriting(totalMs: Long, failed: Boolean): Boolean = failed || totalMs > SLOW_MS

        /**
         * A new player build in the same start (a retry, a failover, the thumbnails screen handing the film back) adds
         * to the steps so far; anything else starts afresh, from the click the first time and from now after that.
         */
        fun next(current: StartStepTrace?, clickMs: Long?, usedClickMs: Long?, nowMs: Long): StartStepTrace {
            if (current != null && nowMs - current.openedAtMs < KEEP_WITHIN_MS &&
                (current.clickMs == null || current.clickMs == clickMs)
            ) return current
            val t0 = clickMs?.takeIf { it != usedClickMs && nowMs - it in 0..CLICK_WITHIN_MS } ?: nowMs
            return StartStepTrace(t0, clickMs, nowMs)
        }
    }
}

internal object StartSteps {
    private const val BEAT_MS = 200L
    private const val STALL_MS = 500L
    private const val WATCH_FOR_MS = 120_000L

    private val lock = Any()
    private var trace: StartStepTrace? = null
    private var run: FilmRun? = null
    private var runClickMs: Long? = null
    private var usedClickMs: Long? = null
    private var watching = false
    private var lastBeatMs = 0L
    private val main by lazy { Handler(Looper.getMainLooper()) }

    private val beat = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            synchronized(lock) {
                val current = trace
                if (!watching || current == null) return
                if (now - lastBeatMs - BEAT_MS >= STALL_MS) current.stall(lastBeatMs + BEAT_MS, now)
                lastBeatMs = now
                if (now - current.openedAtMs > WATCH_FOR_MS) {
                    watching = false
                    return
                }
            }
            main.postDelayed(this, BEAT_MS)
        }
    }

    fun start(clickMs: Long?) {
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            val next = StartStepTrace.next(trace, clickMs, usedClickMs, now)
            if (next !== trace) openRun(next)
            trace = next
            run?.playerBuilt()
            runClickMs = clickMs
            if (watching) return
            watching = true
            lastBeatMs = now
        }
        main.removeCallbacks(beat)
        main.postDelayed(beat, BEAT_MS)
    }

    /** [opens] lets a step that comes before the player build (a link resolve) open the trace itself. */
    fun begin(name: String, opens: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            if (trace == null && opens) trace = StartStepTrace(now, null, now).also(::openRun)
            trace?.begin(name, now)
            FilmRun.waitOf(name)?.let { run?.waitBegan(it, now) }
        }
    }

    fun end(name: String) {
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            trace?.end(name, now)
            FilmRun.waitOf(name)?.let { run?.waitEnded(it, now) }
        }
    }

    private fun openRun(trace: StartStepTrace) {
        run = FilmRun(trace.t0Ms, fromClick = trace.clickMs == trace.t0Ms)
    }

    /** The first play is held back while a soundbar or receiver locks on. */
    fun soundLeadIn(holds: Boolean) = synchronized(lock) {
        val current = run ?: return@synchronized
        val now = SystemClock.elapsedRealtime()
        if (holds) current.waitBegan(FilmRun.SOUND, now) else current.waitEnded(FilmRun.SOUND, now)
    }

    fun runPending(): Boolean = synchronized(lock) { run != null }

    fun runStoodStill() = synchronized(lock) { run?.stoodStill() ?: Unit }

    fun dropRun() = synchronized(lock) { run = null }

    /** The line to write once the film has both its first picture and a moving position. */
    fun sampleRun(nowMs: Long, positionMs: Long, speed: Float, cushionFromMs: Long, cushionToMs: Long): String? =
        synchronized(lock) {
            val current = run ?: return null
            current.sample(nowMs, positionMs, speed)
            if (!current.done) return null
            run = null
            current.waited(FilmRun.CUSHION, cushionFromMs, cushionToMs)
            current.line()
        }

    /** The step still open, else the last one begun. */
    fun lastStep(): String? = synchronized(lock) { trace?.lastStep() }

    inline fun <T> step(name: String, block: () -> T): T {
        begin(name)
        try {
            return block()
        } finally {
            end(name)
        }
    }

    /** Ends the start; the line to write when it took long or failed, else null. */
    fun finish(outcome: String, failed: Boolean): String? {
        val now = SystemClock.elapsedRealtime()
        val line = synchronized(lock) {
            if (failed) run = null else run?.picture(now)
            val current = trace ?: return null
            trace = null
            watching = false
            if (current.clickMs != null) usedClickMs = current.clickMs
            current.lengthOf(StartStepTrace.NO_PICTURE, now)?.let {
                android.util.Log.i("TTFF_STAGE", "EPISODE_GAP: noPictureMs=$it outcome=$outcome")
            }
            current.line(outcome, now).takeIf { StartStepTrace.worthWriting(now - current.t0Ms, failed) }
        }
        main.removeCallbacks(beat)
        return line
    }

    /** The player screen of [clickMs] closed before its start ended; a newer screen's start is left alone. */
    fun cancel(clickMs: Long?) {
        synchronized(lock) {
            if (runClickMs == clickMs) run = null
            val current = trace ?: return
            if (current.clickMs != null && current.clickMs != clickMs) return
            if (clickMs != null) usedClickMs = clickMs
            trace = null
            watching = false
        }
        main.removeCallbacks(beat)
    }
}

/** Ends this start's step trace and puts its line in the playback log. */
internal fun PlayerRuntimeController.finishStartSteps(outcome: String, failed: Boolean) {
    val line = StartSteps.finish(outcome, failed)
    if (userPausedManually || outcome.startsWith("mpv")) StartSteps.dropRun()
    if (line == null) return
    playbackAnalyticsDiagnostics.recordRawEventLine(line)
    com.nuvio.tv.core.util.TtffTrace.mirror(line)
}
