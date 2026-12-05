package com.nuvio.tv.ui.screens.player

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/** What the subtitle style and the plain-subtitle size need from mpv. */
internal data class MpvSubtitleMetricInputs(
    val assSelected: Boolean,
    val fontSize: Double?,
    val marginX: Int?
)

/**
 * A value read from mpv on the mpv worker, kept for the screen. A refresh waits at most a short time; when mpv's core
 * does not answer in time the last value read is used, so the screen never waits on a stuck core.
 */
internal class MpvLastRead<T : Any>(private val worker: MpvWorker) {

    @Volatile
    var last: T? = null
        private set

    /** Called with a fresh value read on the worker. */
    fun update(value: T) {
        last = value
    }

    fun clear() {
        last = null
    }

    /**
     * Reads with [read] on the worker, waiting at most [timeoutMs]. Gives the last value when the read fails or is not
     * done in time; in the second case the worker is marked hung, so the next MPV start does not wait on it.
     */
    suspend fun refresh(timeoutMs: Long, read: () -> T?): T? {
        val finished = AtomicBoolean(false)
        val fresh = withContext(Dispatchers.IO) {
            worker.callOrNull(timeoutMs) {
                try {
                    read()?.also { last = it }
                } finally {
                    finished.set(true)
                }
            }
        }
        if (fresh != null) return fresh
        if (!finished.get()) worker.noteHungRelease()
        return last
    }
}

/** The shown aspect of the video from mpv's reported video params, or null while mpv does not know it yet. */
internal fun mpvVideoAspect(double: (String) -> Double?, long: (String) -> Long?): Float? {
    val direct = double(MpvCachedProperty.VIDEO_OUT_ASPECT) ?: double(MpvCachedProperty.VIDEO_ASPECT)
    if (direct != null && direct > 0.0) return direct.toFloat()
    val width = long(MpvCachedProperty.VIDEO_OUT_DW) ?: long(MpvCachedProperty.VIDEO_W) ?: return null
    val height = long(MpvCachedProperty.VIDEO_OUT_DH) ?: long(MpvCachedProperty.VIDEO_H) ?: return null
    if (width <= 0 || height <= 0) return null
    return width.toFloat() / height.toFloat()
}
