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
    private class Held(val label: String, val heldAt: Long, val release: (by: String, heldMs: Long) -> Unit)

    private var held: Held? = null
    private var running = false
    private val after = ArrayList<() -> Unit>()

    val isHeld: Boolean get() = synchronized(this) { held != null || running }

    /** An older held release runs first, so two exits never overlap. [fallbackMs] bounds the wait. */
    fun hold(label: String, fallbackMs: Long, release: (by: String, heldMs: Long) -> Unit) {
        runNow(BY_NEXT_EXIT)
        val entry = Held(label, now(), release)
        synchronized(this) { held = entry }
        schedule(fallbackMs, Runnable { runIf(entry, BY_TIMER) })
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

    fun finished() {
        pending = false
        released = true
    }
}
