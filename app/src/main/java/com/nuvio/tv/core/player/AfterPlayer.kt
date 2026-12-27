package com.nuvio.tv.core.player

import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Work that makes way for the player: held back while it is open, then run once however often it came due. Held work
 * of every instance runs one after the other, so it does not all start as the screen behind the player comes back.
 */
internal class AfterPlayer(private val scope: CoroutineScope, private val work: suspend () -> Unit) {
    private val waiting = AtomicBoolean(false)

    /** True while the player is open; [work] then runs once it has closed. Never waits itself, so it is safe under a lock. */
    fun holds(): Boolean {
        if (!PlayerSessionTracker.isOpenNow) return false
        if (waiting.compareAndSet(false, true)) scope.launch { runWhenClosed() }
        return true
    }

    private suspend fun runWhenClosed() {
        do {
            PlayerSessionTracker.awaitClosed()
            val ran = turn.withLock { runUnlessOpen() }
        } while (!ran)
    }

    /** False when the player opened again before this one's turn came. */
    private suspend fun runUnlessOpen(): Boolean {
        if (PlayerSessionTracker.isOpenNow) return false
        waiting.set(false)
        try {
            work()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("AfterPlayer", "Held work failed: ${error.javaClass.simpleName}")
        }
        return true
    }

    private companion object {
        val turn = Mutex()
    }
}
