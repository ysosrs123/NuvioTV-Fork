package com.nuvio.tv.ui.screens.player.iec

/**
 * Keep-alive levels for an IEC track. The fixed levels suit the full one second track; a track that
 * opened smaller can never queue that much, so the levels shrink with it and filler never lands in
 * the middle of content that is still arriving on time.
 */
internal object IecKeepAliveLevels {

    /** Content queued while playing; above this the playback thread waits. */
    fun capFrames(sampleRate: Int, bufferFrames: Long): Long =
        limited(IecPassthroughAudioSink.KEEP_ALIVE_CAP_MS, sampleRate, bufferFrames * 3L / 4L)

    /**
     * The cap on an output that needs [floorFrames] queued to keep going: room above the floor, inside the buffer.
     * [raisedFrames] is the cap learned from underruns while playing, 0 for none.
     */
    fun capFrames(sampleRate: Int, bufferFrames: Long, floorFrames: Long, raisedFrames: Long = 0L): Long {
        val raised = if (bufferFrames > 0L) minOf(raisedFrames, bufferFrames * 3L / 4L) else raisedFrames
        val cap = maxOf(capFrames(sampleRate, bufferFrames), raised)
        if (floorFrames <= 0L) return cap
        val above = floorFrames + IecPassthroughAudioSink.KEEP_ALIVE_LOW_WATER_MS * sampleRate / 1000L
        return maxOf(cap, if (bufferFrames > 0L) minOf(above, bufferFrames * 3L / 4L) else above)
    }

    /** The most a held queue is ever topped up to. */
    fun heldMaxFrames(sampleRate: Int, bufferFrames: Long): Long =
        limited(IecOutputStallWatch.MAX_FLOOR_MS, sampleRate, bufferFrames * 3L / 4L)

    /**
     * A held Dolby track: one pause burst lasts 32 ms (E-AC-3) and the stereo 192 kHz output underruns below about
     * 110 ms queued, so a pause keeps [IecPassthroughAudioSink.KEEP_ALIVE_DOLBY_HELD_MS] queued instead.
     */
    fun dolbyHeldFrames(sampleRate: Int, bufferFrames: Long): Long =
        limited(IecPassthroughAudioSink.KEEP_ALIVE_DOLBY_HELD_MS, sampleRate, bufferFrames * 3L / 4L)

    /** Below this the keep-alive adds a padding-only frame. */
    fun lowWaterFrames(sampleRate: Int, bufferFrames: Long): Long =
        limited(IecPassthroughAudioSink.KEEP_ALIVE_LOW_WATER_MS, sampleRate, bufferFrames / 4L)

    private fun limited(ms: Long, sampleRate: Int, shareOfBuffer: Long): Long {
        val frames = ms * sampleRate / 1000L
        return if (shareOfBuffer > 0L) minOf(frames, shareOfBuffer) else frames
    }
}
