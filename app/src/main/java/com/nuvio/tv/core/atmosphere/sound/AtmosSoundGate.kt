package com.nuvio.tv.core.atmosphere.sound

import android.os.Looper
import android.util.Log
import java.util.WeakHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicInteger

/**
 * Keeps the themes' sound out of a player's way: the HDMI output cannot be shared with a film or a trailer.
 * A player holds the gate before it opens its own output and drops it when it is done.
 */
object AtmosSoundGate {
    private val players = WeakHashMap<Any, (() -> Boolean)?>()
    private val open = AtomicInteger(0)
    private val watchers = CopyOnWriteArraySet<(Boolean) -> Unit>()

    /** Where the gate's own lines go; tests listen here. */
    @Volatile internal var log: (String) -> Unit = { Log.i(TAG, it) }

    val busy: Boolean get() = holders > 0

    /** How many players hold the gate now. A holder that says it is no longer playing is let go here. */
    val holders: Int
        get() {
            var gone: ArrayList<Any>? = null
            val left = synchronized(players) {
                if (players.isEmpty()) return 0
                val each = players.entries.iterator()
                while (each.hasNext()) {
                    val entry = each.next()
                    val still = entry.value ?: continue
                    if (!runCatching(still).getOrDefault(true)) {
                        val key = entry.key
                        each.remove()
                        if (key != null) (gone ?: ArrayList<Any>().also { gone = it }).add(key)
                    }
                }
                players.size
            }
            gone?.forEach { log("gate let go by ${who(it)}, it is no longer playing, holders $left") }
            return left
        }

    /**
     * On the main thread this only registers the player and returns; the theme's output closes by itself within
     * a few hundredths of a second. Anywhere else it returns once no theme output is open, or after [waitMs].
     * With [stillHolding] the hold ends by itself as soon as that says no, should the player never drop it.
     */
    fun hold(player: Any, waitMs: Long = 100L, mainThread: Boolean = onMainThread(), stillHolding: (() -> Boolean)? = null) {
        val count = synchronized(players) {
            val fresh = !players.containsKey(player)
            players[player] = stillHolding
            if (fresh) players.size else -1
        }
        if (count >= 0) log("gate taken by ${who(player)}, holders $count")
        watchers.forEach { runCatching { it(mainThread) } }
        if (mainThread) return
        val until = System.nanoTime() + waitMs * 1_000_000L
        while (open.get() > 0 && System.nanoTime() < until) Thread.sleep(2L)
    }

    fun drop(player: Any) {
        val count = synchronized(players) {
            if (!players.containsKey(player)) return
            players.remove(player)
            players.size
        }
        log("gate let go by ${who(player)}, holders $count")
    }

    private fun who(player: Any): String {
        val name = player.javaClass.simpleName
        return when {
            "Trailer" in name -> "trailer"
            "PlayerViewModel" in name -> "film"
            name.isEmpty() -> "player"
            else -> name
        }
    }

    internal fun onMainThread(): Boolean =
        runCatching { Looper.myLooper()?.let { it == Looper.getMainLooper() } ?: false }.getOrDefault(false)

    /**
     * [told] runs on the player's thread each time a player takes the gate, and hears whether that is the main
     * thread, where it must not wait.
     */
    internal fun watch(told: (Boolean) -> Unit) {
        watchers += told
    }

    internal fun unwatch(told: (Boolean) -> Unit) {
        watchers -= told
    }

    internal fun mayOpen(): Boolean = !busy

    internal fun opened() {
        open.incrementAndGet()
    }

    internal fun closed() {
        open.updateAndGet { if (it > 0) it - 1 else 0 }
    }

    internal val openOutputs: Int get() = open.get()

    /** Tests share one process: forget every holder and output another test left behind. */
    internal fun resetForTest() {
        synchronized(players) { players.clear() }
        open.set(0)
        log = { Log.i(TAG, it) }
    }

    private const val TAG = "AtmosphereSound"
}
