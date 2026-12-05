package com.nuvio.tv.core.player

import androidx.annotation.MainThread

/** A Home trailer handed to the details page of [itemId], still playing in the shared trailer player. */
data class TrailerCarry(
    val itemId: String,
    val videoUrl: String,
    val audioUrl: String?,
    val playInBackground: Boolean,
    /** The volume it had on Home: a muted Home trailer stays muted, one with sound keeps it. */
    val volume: Float = 1f
)

internal object TrailerCarryRules {
    /** Only a trailer that is playing the very link Home asked for, with the viewer's switch on, is carried. */
    fun offers(
        switchOn: Boolean,
        videoUrl: String?,
        loadedUrl: String?,
        hasPlayer: Boolean,
        playWhenReady: Boolean,
        ended: Boolean,
        hasMedia: Boolean,
        failed: Boolean = false
    ): Boolean =
        switchOn && !videoUrl.isNullOrBlank() && videoUrl == loadedUrl && hasPlayer && playWhenReady && !ended &&
            hasMedia && !failed
}

/**
 * The carry and the link the shared player holds, on the main thread. [schedule] runs a task after a delay and returns
 * a canceller; [onExpired] gets the item a carry was offered for when nobody claimed it in time.
 */
@MainThread
internal class TrailerCarrySlot(
    private val windowMs: Long,
    private val schedule: (delayMs: Long, task: () -> Unit) -> (() -> Unit),
    private val onExpired: (itemId: String) -> Unit
) {
    var carry: TrailerCarry? = null
        private set
    var loadedUrl: String? = null
        private set
    private var cancelTimer: (() -> Unit)? = null

    fun offer(carry: TrailerCarry) {
        this.carry = carry
        restartTimer()
    }

    /** A new screen took the player: it gets the full window to show the carried trailer. */
    fun onAcquired() {
        if (carry != null) restartTimer()
    }

    /** Another link replaces the carried one, or it failed: the carry is over and its page starts its own trailer. */
    fun onLoaded(url: String?) {
        loadedUrl = url
        val ended = carry?.takeIf { it.videoUrl != url } ?: return
        clear()
        onExpired(ended.itemId)
    }

    /** While a carry is pending the outgoing screen must not stop the carried trailer, and only that one. */
    fun keepsPlaying(): Boolean = carry?.let { it.videoUrl == loadedUrl } == true

    fun pendingFor(videoUrl: String): TrailerCarry? = carry?.takeIf { it.videoUrl == videoUrl && loadedUrl == videoUrl }

    fun claim(videoUrl: String): TrailerCarry? {
        val pending = pendingFor(videoUrl) ?: return null
        clear()
        return pending
    }

    fun drop(itemId: String): Boolean {
        if (carry?.itemId != itemId) return false
        clear()
        return true
    }

    fun clear() {
        carry = null
        cancelTimer?.invoke()
        cancelTimer = null
    }

    fun reset() {
        clear()
        loadedUrl = null
    }

    private fun restartTimer() {
        cancelTimer?.invoke()
        cancelTimer = schedule(windowMs) {
            val expired = carry ?: return@schedule
            carry = null
            cancelTimer = null
            onExpired(expired.itemId)
        }
    }
}
