package com.nuvio.tv.core.player

enum class TeardownStep(val part: String) {
    PAUSE("pause"),
    STOP("stop"),
    DETACH_SURFACE("detach")
}

object PlayerTeardownOrder {
    /**
     * What the screen thread asks of the engine before release(). Detaching the surface waits up to two seconds
     * for the playback thread and is only needed when the next player takes the same surface over; when the
     * screen is left, release() frees the decoder and drops the surface callbacks itself.
     */
    fun beforeRelease(leavingScreen: Boolean): List<TeardownStep> =
        if (leavingScreen) {
            listOf(TeardownStep.PAUSE, TeardownStep.STOP)
        } else {
            listOf(TeardownStep.PAUSE, TeardownStep.STOP, TeardownStep.DETACH_SURFACE)
        }

    fun run(steps: List<TeardownStep>, timing: PlayerTeardownTiming?, act: (TeardownStep) -> Unit) {
        for (step in steps) {
            runCatching { act(step) }
            timing?.mark(step.part)
        }
    }
}

/** Work a closing player may still start: nothing that only fills a list behind playback. */
object ClosingPlayerWork {
    fun mayStartBackgroundLoad(background: Boolean, sessionClosed: Boolean): Boolean = !(background && sessionClosed)
}

/**
 * One thread for cancelling what a leaving player owns. Cancelling a large job tree walks every child; on the
 * screen thread that held Back for seconds. Each call works on the jobs it is given, so a player opened right
 * after cannot lose its own.
 */
object PlayerTeardownThread {
    internal var execute: (Runnable) -> Unit = { executor.execute(it) }

    private val executor by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { r ->
            Thread(r, "player-teardown").apply { isDaemon = true }
        }
    }

    fun cancel(jobs: List<kotlinx.coroutines.Job>, done: ((spentMs: Long) -> Unit)? = null) {
        if (jobs.isEmpty() && done == null) return
        execute(Runnable {
            val startedAt = System.nanoTime()
            for (job in jobs) runCatching { job.cancel() }
            done?.invoke((System.nanoTime() - startedAt) / 1_000_000L)
        })
    }
}

/** How long each part of a teardown held the screen thread. Durations only. */
class PlayerTeardownTiming(
    private val site: String,
    private val now: () -> Long = android.os.SystemClock::elapsedRealtime
) {
    private val startedAt = now()
    private var lastAt = startedAt
    private val parts = LinkedHashMap<String, Long>()

    var hadEngine = false

    private var offMainMs: Long? = null
    private var offMainRanOnMain = false

    /** Work handed to another thread after the screen thread was let go, such as the session close. */
    fun offMain(ms: Long, ranOnMain: Boolean) {
        offMainMs = ms
        offMainRanOnMain = ranOnMain
    }

    fun mark(part: String) {
        val at = now()
        parts[part] = (parts[part] ?: 0L) + (at - lastAt)
        lastAt = at
    }

    private val details = LinkedHashMap<String, Long>()

    /** One call inside a step, shown on the line only when it took [DETAIL_MIN_MS] or more. */
    fun <T> measure(call: String, block: () -> T): T {
        val from = now()
        try {
            return block()
        } finally {
            details[call] = (details[call] ?: 0L) + (now() - from)
        }
    }

    fun totalMs(): Long = lastAt - startedAt

    /** The calls of [DETAIL_MIN_MS] or more, as `calls=a:1,b:2`, or empty. */
    fun slowCalls(): String = details.entries.filter { it.value >= DETAIL_MIN_MS }
        .takeIf { it.isNotEmpty() }
        ?.joinToString(",", prefix = "calls=") { "${it.key}:${it.value}" }
        .orEmpty()

    /** Parts and total, for the line of a later release that this teardown started. */
    fun brief(): String = parts.entries.joinToString(",") { "${it.key}:${it.value}" } + " nowMs=${totalMs()}"

    private var leftNow: String? = null

    /** Back was handled by [now] before this release: what it held the screen thread for, and how long it waited. */
    fun releasedLater(now: PlayerTeardownTiming, heldMs: Long, by: String) {
        leftNow = "now=${now.brief()} heldMs=$heldMs by=$by"
    }

    fun worthKeeping(): Boolean = hadEngine || totalMs() >= SLOW_MS || (offMainMs ?: 0L) >= SLOW_MS

    /** [finished] false is the line left behind before the engine is asked, in case the wait never ends. */
    fun line(finished: Boolean): String {
        val spent = parts.entries.joinToString(" ") { "${it.key}=${it.value}ms" }
        val end = if (finished) "total=${totalMs()}ms" else "engine=next"
        val handedOff = offMainMs?.takeIf { finished }?.let {
            "mainMs=${totalMs()} cancelOffMainMs=$it cancelOnMain=${if (offMainRanOnMain) 1 else 0}"
        }.orEmpty()
        val slowCalls = if (finished) slowCalls() else ""
        val later = leftNow?.takeIf { finished }.orEmpty()
        return listOf("PLAYER_TEARDOWN", "site=$site", spent, end, handedOff, slowCalls, later)
            .filter { it.isNotEmpty() }
            .joinToString(" ")
    }

    companion object {
        const val SITE_EXIT = "exit"
        const val SITE_SWITCH = "switch"
        const val SITE_BACKGROUND = "background"
        const val SLOW_MS = 250L
        const val DETAIL_MIN_MS = 5L
    }
}
