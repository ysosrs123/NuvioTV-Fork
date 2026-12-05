package com.nuvio.tv.ui.screens.player.iec

import androidx.media3.exoplayer.audio.AudioSink

/**
 * After a slow IEC output hands TrueHD or DTS-HD to Android's own route, some boxes never start that route mid-film:
 * the sound position stands still while the film plays. Standing still for [restartAfterNanos] restarts the playback
 * at the same spot; standing still again for [decodeAfterNanos] after that sends the sound to PCM. The second wait
 * is longer, so a receiver that takes a while to lock on again keeps its bitstream. Measures only while playing,
 * from the moment it is armed or the sink is flushed, and stops once the position has moved [movedUs] on.
 */
internal class IecFallbackStartWatch(
    private val restartAfterNanos: Long = 1_500_000_000L,
    private val decodeAfterNanos: Long = 3_000_000_000L,
    private val movedUs: Long = 300_000L
) {
    enum class Step(val label: String) { RESTART("restart"), DECODE("decode") }

    private var armed = false
    private var restarted = false
    private var sinceNanos = NEVER
    private var anchorUs = 0L

    val isArmed: Boolean get() = armed

    fun arm() {
        armed = true
        restarted = false
        sinceNanos = NEVER
    }

    fun disarm() {
        armed = false
        restarted = false
        sinceNanos = NEVER
    }

    fun onFlush() {
        sinceNanos = NEVER
    }

    fun note(nowNanos: Long, positionUs: Long, playing: Boolean): Step? {
        if (!armed) return null
        if (!playing || positionUs == AudioSink.CURRENT_POSITION_NOT_SET) {
            sinceNanos = NEVER
            return null
        }
        if (sinceNanos == NEVER) {
            sinceNanos = nowNanos
            anchorUs = positionUs
            return null
        }
        if (positionUs - anchorUs >= movedUs) {
            disarm()
            return null
        }
        if (nowNanos - sinceNanos < if (restarted) decodeAfterNanos else restartAfterNanos) return null
        sinceNanos = NEVER
        if (!restarted) {
            restarted = true
            return Step.RESTART
        }
        disarm()
        return Step.DECODE
    }

    private companion object {
        const val NEVER = Long.MIN_VALUE
    }
}
