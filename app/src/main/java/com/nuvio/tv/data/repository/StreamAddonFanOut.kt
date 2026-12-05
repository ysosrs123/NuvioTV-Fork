package com.nuvio.tv.data.repository

import android.app.ActivityManager
import android.content.Context
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore

/**
 * How many stream add-ons are asked at the same time. Measured on the Fire Stick 4K Max (2 GB): 15 add-ons asked at
 * once were fine, 30 took Java memory to 135 MB and froze the screen for up to 1.2 s while their answers were read.
 * So a box under 2.5 GB with more than 15 add-ons asks [AT_ONCE] at a time, in the viewer's add-on order; every
 * other set-up asks them all at once as before. Results still show as each add-on answers. An add-on that has not
 * answered after [LANE_HOLD_MS] hands its lane on and keeps waiting for its own answer, so dead add-ons at the top
 * of the list do not hold the others back for their whole timeout.
 */
internal object StreamAddonFanOut {
    const val AT_ONCE = 8
    const val ALL_AT_ONCE_UP_TO = 15
    const val SMALL_BOX_RAM_BYTES = 2_560L * 1024 * 1024
    const val LANE_HOLD_MS = 4_000L

    /** Null when every add-on is asked at once. An unknown memory size counts as a big box. */
    fun limit(totalMemBytes: Long, streamAddons: Int): Int? =
        AT_ONCE.takeIf { totalMemBytes in 1 until SMALL_BOX_RAM_BYTES && streamAddons > ALL_AT_ONCE_UP_TO }

    fun totalMemBytes(context: Context): Long = runCatching {
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.getMemoryInfo(info)
        info.totalMem
    }.getOrDefault(0L)
}

internal class AddonLanes(lanes: Int, private val holdMs: Long = StreamAddonFanOut.LANE_HOLD_MS) {
    private val semaphore = Semaphore(lanes)

    inner class Lane internal constructor() {
        private val held = AtomicBoolean(true)
        internal var timer: Job? = null

        fun release() {
            if (!held.compareAndSet(true, false)) return
            timer?.cancel()
            semaphore.release()
        }
    }

    /** Waits for a lane; it goes back by [Lane.release] or by itself after [holdMs], whichever comes first. */
    suspend fun acquire(scope: CoroutineScope): Lane {
        semaphore.acquire()
        return Lane().also { lane ->
            lane.timer = scope.launch {
                delay(holdMs)
                lane.release()
            }
        }
    }
}
