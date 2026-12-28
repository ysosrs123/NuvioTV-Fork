package com.nuvio.tv.core.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Tracks whether the in-app player is open, from controller creation until the player exits.
 * Unlike TvRecommendationManager.isPlaybackActive it stays set while paused, buffering or seeking,
 * so work hidden behind the player can wait for it to close instead of competing with playback.
 * Sessions are counted because the next player can open before the previous one is cleared.
 *
 * [settled] is false while the newest session starts a stream and for [SETTLE_MS] after its first frame, so
 * optional network work can wait for playback to settle in.
 */
object PlayerSessionTracker {
    const val SETTLE_MS = 60_000L

    /** A stream that never shows a frame does not hold [settled] back for longer than this. */
    const val NO_FRAME_SETTLE_MS = 120_000L

    private data class Counts(val players: Int = 0, val trailers: Int = 0) {
        val hasPlayback: Boolean get() = players > 0 || trailers > 0
    }

    private val openSessions = MutableStateFlow(Counts())
    val livePlayback = MutableStateFlow(false)

    /** Full players and Live TV hold bulk imports. Home trailers may share first loads. */
    val bulkPlaybackActive: Flow<Boolean> = combine(openSessions, livePlayback) { sessions, live ->
        sessions.players > 0 || live
    }.distinctUntilChanged()

    val hasBulkPlayback: Boolean get() = hasOpenSession || livePlayback.value

    /** Synchronous worker checkpoints must not wait for a UI collector to observe the session. */
    val hasOpenSession: Boolean get() = openSessions.value.players > 0

    val hasOpenTrailer: Boolean get() = openSessions.value.trailers > 0

    // Background work yields to previews too. Watch-progress refresh still follows full players.
    val hasPlayback: Boolean get() = openSessions.value.hasPlayback
    val playbackActive: Flow<Boolean> = openSessions.map { it.hasPlayback }.distinctUntilChanged()

    private val pressure = java.util.concurrent.ConcurrentHashMap<Any, () -> Boolean>()
    val playbackUnstable: Boolean get() = pressure.values.any { it() }

    val isSessionOpen: Flow<Boolean> = openSessions.map { it.players > 0 }.distinctUntilChanged()

    val isOpenNow: Boolean get() = openSessions.value.hasPlayback

    private val settledState = MutableStateFlow(true)

    val settled: StateFlow<Boolean> = settledState.asStateFlow()

    /** The newest session's stream has shown its first frame; false while it starts a stream. */
    @Volatile var firstFrameShown: Boolean = false
        private set

    internal var timerScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    internal var closeHandOff: (Runnable) -> Unit = { PlayerTeardownThread.execute(it) }

    internal var onMainThread: () -> Boolean = {
        runCatching { android.os.Looper.myLooper() == android.os.Looper.getMainLooper() }.getOrDefault(false)
    }

    private val lock = Any()
    private var current: Session? = null
    private var timer: Job? = null
    private var generation = 0L

    fun open(): Session {
        openSessions.update { it.copy(players = it.players + 1) }
        return Session().also { it.streamStarting() }
    }

    fun openTrailer(unstable: () -> Boolean = { true }): Session {
        val key = Any(); pressure[key] = unstable
        openSessions.update { it.copy(trailers = it.trailers + 1) }
        return Session(isTrailer = true, releasePressure = { pressure.remove(key) }).also { it.streamStarting() }
    }

    private fun unsettle(session: Session, ms: Long) = synchronized(lock) {
        firstFrameShown = ms == SETTLE_MS
        current = session
        timer?.cancel()
        val gen = ++generation
        settledState.value = false
        timer = timerScope.launch {
            delay(ms)
            synchronized(lock) { if (generation == gen) settledState.value = true }
        }
    }

    private fun settle(session: Session) = synchronized(lock) {
        if (current === session || !openSessions.value.hasPlayback) {
            current = null
            firstFrameShown = false
            timer?.cancel()
            timer = null
            generation++
            settledState.value = true
        }
    }

    private fun firstFrameOf(session: Session) = synchronized(lock) {
        if (current === session) unsettle(session, SETTLE_MS)
    }

    class Session internal constructor(
        private val isTrailer: Boolean = false,
        private val releasePressure: () -> Unit = {}
    ) {
        private val closed = AtomicBoolean(false)
        private val starting = AtomicBoolean(false)

        /** A stream is being prepared; nothing is settled until its first frame and a minute after it. */
        fun streamStarting() {
            if (closed.get()) return
            starting.set(true)
            unsettle(this, NO_FRAME_SETTLE_MS)
        }

        /** Only the first frame after [streamStarting] counts. */
        fun firstFrame() {
            if (!closed.get() && starting.compareAndSet(true, false)) firstFrameOf(this)
        }

        val isClosed: Boolean get() = closed.get()

        /**
         * Safe to call more than once; only the first call closes the session and returns true. The session counts
         * as closed at once, while the open count and [settled] change on [closeHandOff]: collectors on the screen
         * thread then run after Back instead of inside it. [done] gets the time that took.
         */
        fun close(done: ((spentMs: Long, ranOnMain: Boolean) -> Unit)? = null): Boolean {
            if (!closed.compareAndSet(false, true)) return false
            closeHandOff(Runnable {
                releasePressure()
                val startedAt = System.nanoTime()
                if (isTrailer) {
                    openSessions.update { it.copy(trailers = (it.trailers - 1).coerceAtLeast(0)) }
                } else {
                    openSessions.update { it.copy(players = (it.players - 1).coerceAtLeast(0)) }
                }
                settle(this)
                done?.invoke((System.nanoTime() - startedAt) / 1_000_000L, onMainThread())
            })
            return true
        }
    }
}
