package com.nuvio.tv.core.player

/**
 * The release of a player left with Back, held until the screen it returns to has drawn. There is one slot for the
 * whole app. Whatever needs the decoder, the audio output or the display mode back first runs the held release with
 * [runNow] (the next player, the ViewModel being cleared, the app leaving the foreground), and [afterRelease] work
 * waits for it. The release runs on the screen thread, where ExoPlayer was built and has to be released.
 *
 * Screen thread only.
 */
class PlayerExitSlot(
    private val schedule: (delayMs: Long, work: Runnable) -> Unit,
    private val now: () -> Long,
    private val log: (String) -> Unit
) {
    private class Held(
        val label: String,
        val heldAt: Long,
        var early: (() -> Unit)?,
        val release: (by: String, heldMs: Long) -> Unit
    )

    private var held: Held? = null
    private var running = false
    private val after = ArrayList<() -> Unit>()

    val isHeld: Boolean get() = synchronized(this) { held != null || running }

    /**
     * An older held release runs first, so two exits never overlap. [fallbackMs] bounds the wait. [early] is a part
     * of the release that may run on its own message after [earlyMs], so the screen thread is not held for both
     * parts at once; whatever runs the release first runs [early] first if it has not run yet.
     */
    fun hold(
        label: String,
        fallbackMs: Long,
        early: (() -> Unit)? = null,
        earlyMs: Long = EARLY_MS,
        release: (by: String, heldMs: Long) -> Unit
    ) {
        runNow(BY_NEXT_EXIT)
        val entry = Held(label, now(), early, release)
        synchronized(this) { held = entry }
        if (early != null) schedule(earlyMs, Runnable { runEarly(entry) })
        schedule(fallbackMs, Runnable { runIf(entry, BY_TIMER) })
    }

    private fun takeEarly(entry: Held): (() -> Unit)? = synchronized(this) {
        entry.early.also { entry.early = null }
    }

    private fun runEarly(entry: Held) {
        val early = synchronized(this) { if (held !== entry) null else takeEarly(entry) } ?: return
        val startedAt = now()
        try {
            early()
        } catch (error: Throwable) {
            log("PLAYER_EXIT_EARLY: label=${entry.label} failed ${error.javaClass.simpleName}: ${error.message}")
        }
        log("PLAYER_EXIT_EARLY: label=${entry.label} afterMs=${startedAt - entry.heldAt} earlyMs=${now() - startedAt}")
    }

    /** Runs the held release on this thread at once. False when nothing was held or it is already running. */
    fun runNow(by: String): Boolean = runIf(null, by)

    /** Runs the held release as the next piece of work on the screen thread, after the frame being built now. */
    fun runSoon(by: String) {
        val entry = synchronized(this) { held } ?: return
        schedule(0L, Runnable { runIf(entry, by) })
    }

    /** Runs [action] now when no release is held, otherwise right after the held one has run. */
    fun afterRelease(action: () -> Unit) {
        val runAtOnce = synchronized(this) {
            if (held == null && !running) {
                true
            } else {
                after += action
                false
            }
        }
        if (runAtOnce) action()
    }

    private fun runIf(expected: Held?, by: String): Boolean {
        val entry = synchronized(this) {
            val current = held ?: return false
            if (expected != null && current !== expected) return false
            held = null
            running = true
            current
        }
        val startedAt = now()
        val heldMs = startedAt - entry.heldAt
        try {
            takeEarly(entry)?.let { early ->
                try {
                    early()
                } catch (error: Throwable) {
                    log("PLAYER_EXIT_EARLY: label=${entry.label} failed ${error.javaClass.simpleName}: ${error.message}")
                }
            }
            entry.release(by, heldMs)
        } catch (error: Throwable) {
            log("PLAYER_EXIT_RELEASE: label=${entry.label} failed ${error.javaClass.simpleName}: ${error.message}")
        } finally {
            val waiting = synchronized(this) {
                running = false
                after.toList().also { after.clear() }
            }
            log("PLAYER_EXIT_RELEASE: label=${entry.label} by=$by heldMs=$heldMs releaseMs=${now() - startedAt}")
            for (action in waiting) {
                try {
                    action()
                } catch (error: Throwable) {
                    log("PLAYER_EXIT_RELEASE: after-release work failed ${error.javaClass.simpleName}")
                }
            }
        }
        return true
    }

    companion object {
        const val BY_SCREEN = "screen"
        const val BY_TIMER = "timer"
        const val BY_NEXT_PLAYER = "next_player"
        const val BY_NEXT_EXIT = "next_exit"
        const val BY_CLEARED = "cleared"
        const val BY_BACKGROUND = "background"
        const val BY_EXIT = "exit"

        /** Longest the release waits for the screen returned to; the fade between screens is 180 ms (V2) or 350 ms. */
        const val FALLBACK_MS = 1_500L

        /** The early part waits for the first frames of the screen returned to, and runs before the V2 fade ends. */
        const val EARLY_MS = 120L

        val shared: PlayerExitSlot by lazy {
            val main = android.os.Handler(android.os.Looper.getMainLooper())
            PlayerExitSlot(
                schedule = { delayMs, work -> main.postDelayed(work, delayMs) },
                now = android.os.SystemClock::elapsedRealtime,
                log = { android.util.Log.i("PlayerExit", it) }
            )
        }
    }
}

/**
 * One player's side of leaving at once: [begin] when the exit starts, [finished] once the held release ran. The
 * exit's own flush is the only one: later flushes of the same player (the release, the ViewModel being cleared)
 * save no progress and send no stop again.
 */
class PlayerExitState {
    @Volatile
    var pending = false
        private set

    @Volatile
    var released = false
        private set

    @Volatile
    private var flushed = false

    fun begin(): Boolean {
        if (pending || released) return false
        pending = true
        return true
    }

    fun flushed() {
        flushed = true
    }

    fun skipFlush(): Boolean = flushed

    /** Back has been pressed: a tracker start still waiting must not go out after the exit's stop. */
    val left: Boolean get() = pending || released

    fun finished() {
        pending = false
        released = true
    }
}

/**
 * The exit's progress save and tracker stop, run on a thread of their own so Back does not wait for them. The held
 * release waits for it with [await] before anything of the player is torn down.
 */
class PlayerExitFlush(private val execute: (Runnable) -> Unit = { executor.execute(it) }) {
    private val done = java.util.concurrent.CountDownLatch(1)

    @Volatile
    var spentMs = -1L
        private set

    @Volatile
    var failure: Throwable? = null
        private set

    fun start(work: () -> Unit) {
        val run = Runnable {
            val startedAt = System.nanoTime()
            try {
                work()
            } catch (error: Throwable) {
                failure = error
            } finally {
                spentMs = (System.nanoTime() - startedAt) / 1_000_000L
                done.countDown()
            }
        }
        try {
            execute(run)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            run.run()
        }
    }

    val isDone: Boolean get() = done.count == 0L

    fun await(timeoutMs: Long): Boolean = done.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)

    companion object {
        const val WAIT_MS = 2_000L

        private val executor by lazy {
            java.util.concurrent.Executors.newSingleThreadExecutor { r ->
                Thread(r, "player-exit-flush").apply { isDaemon = true }
            }
        }
    }
}
