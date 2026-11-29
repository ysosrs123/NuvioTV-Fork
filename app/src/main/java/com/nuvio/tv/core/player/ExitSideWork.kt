package com.nuvio.tv.core.player

import android.util.Log

/**
 * Calls the player's teardown makes to the system that need no answer (a broadcast, unregistering a listener).
 * When the player screen is left they run here, one after the other, instead of on the screen thread, where each
 * binder call can take tens of milliseconds on a busy Fire TV Stick.
 */
object ExitSideWork {
    private val executor by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { work ->
            Thread(work, "PlayerExitWork").apply { isDaemon = true }
        }
    }

    @Volatile
    internal var runner: (Runnable) -> Unit = { work -> executor.execute(work) }

    fun post(name: String, work: () -> Unit) {
        val task = Runnable {
            try {
                work()
            } catch (error: Exception) {
                Log.w(TAG, "$name failed", error)
            }
        }
        try {
            runner(task)
        } catch (error: Throwable) {
            task.run()
        }
    }

    private const val TAG = "PlayerExitWork"
}
