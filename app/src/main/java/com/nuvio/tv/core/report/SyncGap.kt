package com.nuvio.tv.core.report

/**
 * How far picture and sound are apart as they leave the box: the time in the film of a picture when the decoder reports
 * it on screen, less the time in the film the sound output has reached at that moment. Below zero the sound is ahead.
 * What the TV and the sound system add after the box is not in it, nor is the viewer's own audio delay, which moves the
 * picture on purpose and is in the report by itself.
 *
 * Measured over [FRAMES] pictures some seconds after each start or jump and every [EVERY_NS] after that. The sound and
 * picture calls come from the playback thread; [restart] and [gapMs] from any.
 */
internal class SyncGap(private val on: () -> Boolean = { true }) {
    private val gapsUs = LongArray(FRAMES)
    private var count = 0
    private var dueAtNs = 0L
    private var soundUs = 0L
    private var soundAtNs = 0L
    private var measuring = false

    @Volatile private var restarted = true

    /** The middle of the last measurement, or null before one. */
    @Volatile var gapMs: Int? = null
        private set

    fun restart() {
        gapMs = null
        restarted = true
    }

    /** Whether the decoder has to report the pictures it shows now. */
    fun wantsFrames(nowNs: Long): Boolean {
        beginAgain(nowNs)
        return measuring && nowNs >= dueAtNs
    }

    private fun beginAgain(nowNs: Long) {
        if (!restarted) return
        restarted = false
        measuring = on()
        count = 0
        soundAtNs = 0L
        dueAtNs = nowNs + AFTER_START_NS
    }

    fun onSound(positionUs: Long, nowNs: Long) {
        soundUs = positionUs
        soundAtNs = nowNs
    }

    /** Returns a line for the report when this picture completes a measurement. */
    fun onShown(pictureUs: Long, shownNs: Long): String? {
        beginAgain(shownNs)
        if (!measuring || soundAtNs == 0L || shownNs < dueAtNs) return null
        val sinceSoundNs = shownNs - soundAtNs
        if (sinceSoundNs !in -SOUND_READ_MAX_AGE_NS..SOUND_READ_MAX_AGE_NS) return null
        gapsUs[count++] = pictureUs - (soundUs + sinceSoundNs / 1_000L)
        if (count < FRAMES) return null
        count = 0
        dueAtNs = shownNs + EVERY_NS
        gapsUs.sort()
        val middleUs = gapsUs[FRAMES / 2]
        gapMs = (middleUs / 1_000L).coerceIn(-MOST_MS, MOST_MS).toInt()
        return "pictureMinusSoundMs=$gapMs lowMs=${gapsUs[FRAMES / 10] / 1_000L} highMs=${gapsUs[FRAMES - 1 - FRAMES / 10] / 1_000L} " +
            "frames=$FRAMES"
    }

    companion object {
        const val FRAMES = 24
        const val AFTER_START_NS = 5_000_000_000L
        const val EVERY_NS = 60_000_000_000L
        const val SOUND_READ_MAX_AGE_NS = 100_000_000L
        private const val MOST_MS = 60_000L

        const val PROPERTY = "debug.arc.syncgap"
    }
}
