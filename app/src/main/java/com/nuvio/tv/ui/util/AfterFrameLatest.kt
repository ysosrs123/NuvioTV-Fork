package com.nuvio.tv.ui.util

import android.os.Handler
import android.os.Looper
import android.view.Choreographer

/** Applies only the newest posted value, once the frame that was being drawn has finished. */
class AfterFrameLatest<T : Any>(
    private val schedule: (Runnable) -> Unit,
    private val cancelScheduled: (Runnable) -> Unit,
    private val apply: (T) -> Unit
) {
    private var pending: T? = null
    private var scheduled = false
    private val run = Runnable {
        scheduled = false
        val value = pending ?: return@Runnable
        pending = null
        apply(value)
    }

    fun post(value: T) {
        pending = value
        if (scheduled) return
        scheduled = true
        schedule(run)
    }

    /** Applies [value] at once and drops anything still waiting, for when no further frame may come. */
    fun applyNow(value: T) {
        cancel()
        apply(value)
    }

    fun cancel() {
        pending = null
        if (scheduled) cancelScheduled(run)
        scheduled = false
    }

    companion object {
        fun onMainAfterNextFrame(): Pair<(Runnable) -> Unit, (Runnable) -> Unit> {
            val handler = Handler(Looper.getMainLooper())
            val callbacks = HashMap<Runnable, Choreographer.FrameCallback>()
            val schedule = { task: Runnable ->
                val callback = Choreographer.FrameCallback {
                    callbacks.remove(task)
                    handler.post(task)
                }
                callbacks[task] = callback
                Choreographer.getInstance().postFrameCallback(callback)
            }
            val cancel = { task: Runnable ->
                callbacks.remove(task)?.let { Choreographer.getInstance().removeFrameCallback(it) }
                handler.removeCallbacks(task)
            }
            return schedule to cancel
        }
    }
}
