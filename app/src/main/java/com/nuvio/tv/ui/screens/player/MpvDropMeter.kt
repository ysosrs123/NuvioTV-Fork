package com.nuvio.tv.ui.screens.player

/** The share of a film's frames MPV dropped, from its own drop count and the time the film has played. */
internal class MpvDropMeter {
    private var mediaKey: String? = null
    private var firstDrops = 0
    private var lastDrops = 0
    private var playedMs = 0L
    private var lastTickMs = 0L
    private var wasPlaying = false

    fun note(key: String, nowMs: Long, playing: Boolean, drops: MpvFrameDrops?) {
        val total = drops?.let { (it.outputDropped ?: 0) + (it.decoderDropped ?: 0) }
        // MPV counts from zero again for each file it opens.
        if (key != mediaKey || (total != null && total < lastDrops)) {
            mediaKey = key
            firstDrops = total ?: 0
            lastDrops = firstDrops
            playedMs = 0L
            wasPlaying = false
        }
        if (playing && wasPlaying) playedMs += (nowMs - lastTickMs).coerceAtLeast(0L)
        if (total != null) lastDrops = total
        lastTickMs = nowMs
        wasPlaying = playing
    }

    /** Null until [SoftwareDecodeCheck.MIN_FRAMES] frames were due. */
    fun droppedPercent(key: String, filmFps: Double?): Int? {
        if (key != mediaKey || filmFps == null || filmFps <= 0.0) return null
        val due = playedMs * filmFps / 1_000.0
        if (due < SoftwareDecodeCheck.MIN_FRAMES) return null
        return ((lastDrops - firstDrops) * 100 / due).toInt().coerceIn(0, 100)
    }
}
