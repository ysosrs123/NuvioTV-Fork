package com.nuvio.tv.core.player.thumbnail

/** A title's thumbnails are only made while the player screen is in front; Home or another app makes them wait. */
internal object ForegroundGate {
    /** The pass that finishes after the player closed carries on anywhere in Arc, and waits only while another app is in front. */
    fun waits(hostResumed: Boolean, playerClosed: Boolean, appInFront: Boolean = true): Boolean =
        if (playerClosed) !appInFront else !hostResumed

    /**
     * The pass that finishes after the player closed also waits while someone is moving around Arc, so the screens they
     * use keep the CPU; it carries on once no key has been pressed for [QUIET_MS].
     */
    fun busy(playerClosed: Boolean, msSinceKey: Long): Boolean = playerClosed && msSinceKey in 0 until QUIET_MS

    const val QUIET_MS = 5_000L

    /**
     * Moves a generating-screen clock on by the time away from [awayFromMs] to [nowMs], so being away never counts as
     * a stall. 0 = not set.
     */
    fun shifted(atMs: Long, awayFromMs: Long, nowMs: Long): Long =
        if (atMs <= 0L || nowMs <= awayFromMs) atMs else atMs + nowMs - maxOf(atMs, awayFromMs)
}
