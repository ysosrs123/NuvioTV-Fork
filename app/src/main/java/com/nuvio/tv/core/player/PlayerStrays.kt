package com.nuvio.tv.core.player

import android.util.Log
import com.nuvio.tv.core.report.StackReadGuard
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicInteger

/**
 * A released player whose playback thread has not finished yet still holds its decoder and its whole buffer.
 * release() stops waiting after its timeout, so a box that is slow or stuck can collect several of them when
 * sources fail one after another. The next player waits a moment for them, and the crash snapshot counts them.
 */
object PlayerStrays {
    private const val TAG = "PlayerStrays"
    private const val PLAYBACK_THREAD = "ExoPlayer:Playback"
    private const val DECODER_THREAD = "ExoPlayer:MediaCodecAsyncAdapter"

    /** The trailer player and the intro sound can each be alive beside the main player. */
    const val ALLOWED_BESIDE_MAIN = 2
    const val MAX_WAIT_MS = 4_000L
    private const val POLL_MS = 100L
    private const val FRAMES_SHOWN = 4

    private val mpvCores = AtomicInteger(0)

    fun playbackThreads(): Int = count(threadNames(), PLAYBACK_THREAD)

    @Volatile private var lastReleaseTimeoutAtMs = Long.MIN_VALUE / 2

    /**
     * A release that used up its whole timeout left a decoder the box may never give back. A later release that
     * finishes in time shows the decoder came back, so the memory of the stuck one ends there.
     */
    fun noteRelease(releaseMs: Long, timeoutMs: Long, nowMs: Long) {
        if (releaseTimedOut(releaseMs, timeoutMs)) {
            lastReleaseTimeoutAtMs = nowMs
            Log.w(TAG, "PLAYER_RELEASE_TIMED_OUT releaseMs=$releaseMs timeoutMs=$timeoutMs")
        } else if (timeoutMs > 0L) {
            lastReleaseTimeoutAtMs = Long.MIN_VALUE / 2
        }
    }

    fun releaseTimedOutRecently(nowMs: Long): Boolean = nowMs - lastReleaseTimeoutAtMs < STUCK_DECODER_MEMORY_MS

    internal fun releaseTimedOut(releaseMs: Long, timeoutMs: Long): Boolean = timeoutMs > 0L && releaseMs >= timeoutMs

    /** How long a timed-out release makes a silent playback thread count as stuck rather than slow. */
    const val STUCK_DECODER_MEMORY_MS = 15 * 60_000L

    /** libmpv cores started and not yet torn down, those still closing on the mpv worker included. */
    fun mpvPlayers(): Int = mpvCores.get().coerceAtLeast(0)

    fun mpvStarted() {
        mpvCores.incrementAndGet()
    }

    fun mpvGone() {
        mpvCores.decrementAndGet()
    }

    /**
     * Before a player is built: waits until earlier players have finished closing, at most [MAX_WAIT_MS].
     * Returns the time waited.
     */
    suspend fun awaitGone(allowed: Int = ALLOWED_BESIDE_MAIN, maxWaitMs: Long = MAX_WAIT_MS, includeMpv: Boolean = false): Long {
        fun left() = playbackThreads() + if (includeMpv) mpvPlayers() else 0
        var waited = 0L
        while (waited < maxWaitMs && left() > allowed) {
            delay(POLL_MS)
            waited += POLL_MS
        }
        if (waited > 0L) {
            val mpv = if (includeMpv) " mpv=${mpvPlayers()}" else ""
            Log.i(TAG, "PLAYER_STRAYS waitedMs=$waited left=${left()}$mpv allowed=$allowed")
        }
        return waited
    }

    /** One line for the crash snapshot when more players are alive than there should be, else null. */
    fun line(): String? = runCatching {
        // Stopping every thread for its stack is only worth it when there is something to show.
        if (count(threadNames(), PLAYBACK_THREAD) <= ALLOWED_BESIDE_MAIN + 1 || !StackReadGuard.mayRead()) return@runCatching null
        val threads = Thread.getAllStackTraces()
        val playback = threads.filterKeys { it.name.startsWith(PLAYBACK_THREAD) }
        if (playback.size <= ALLOWED_BESIDE_MAIN + 1) return@runCatching null
        val decoders = threads.keys.count { it.name.startsWith(DECODER_THREAD) }
        describe(playback.size, decoders, playback.values.map { stack -> stack.take(FRAMES_SHOWN).map { "${it.className}.${it.methodName}" } })
    }.getOrNull()

    internal fun describe(players: Int, decoders: Int, stacks: List<List<String>>): String {
        val where = stacks.filter { it.isNotEmpty() }.groupingBy { it.joinToString(" < ") }.eachCount()
            .entries.sortedByDescending { it.value }.take(2).joinToString("; ") { "${it.value}x ${it.key}" }
        return "Players alive: $players playback threads, $decoders video decoders" + if (where.isEmpty()) "" else "; waiting in $where"
    }

    internal fun count(names: List<String>, prefix: String): Int = names.count { it.startsWith(prefix) }

    private fun threadNames(): List<String> {
        var group = Thread.currentThread().threadGroup
        while (group?.parent != null) group = group.parent
        val root = group ?: return emptyList()
        val all = arrayOfNulls<Thread>(root.activeCount() * 2 + 16)
        val n = root.enumerate(all, true)
        return all.take(n).mapNotNull { it?.name }
    }
}
