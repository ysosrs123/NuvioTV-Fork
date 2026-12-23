package com.nuvio.tv.ui.screens.player

import java.util.concurrent.atomic.AtomicInteger

internal object PlayerAudioUnderrunCounter {
    private val count = AtomicInteger(0)

    @Volatile
    private var outputTrack: Int? = null

    @Volatile
    private var directTrack: Int? = null

    fun reset() {
        count.set(0)
        outputTrack = null
        directTrack = null
    }

    /** A negative count means the track has not been read yet; the last real count stays. */
    fun noteOutputTrack(underruns: Int?) {
        if (underruns != null && underruns < 0) return
        outputTrack = underruns
    }

    fun outputTrack(): Int? = outputTrack

    /** The last count a direct compressed track gave; a missed read keeps it. */
    fun noteDirectTrack(underruns: Int?) {
        if (underruns != null && underruns >= 0) directTrack = underruns
    }

    fun directTrack(): Int? = directTrack

    fun record() {
        count.incrementAndGet()
    }

    fun current(): Int = count.get()
}
