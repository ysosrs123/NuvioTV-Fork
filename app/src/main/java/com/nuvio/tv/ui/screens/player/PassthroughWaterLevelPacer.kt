package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import kotlin.math.min

internal class PassthroughWaterLevelPacer(
    private val onDiagnosticEvent: ((String) -> Unit)? = null
) {
    private var playing: Boolean = false
    private var frozenPlayingMs: Long = 0L
    private var playStartedAtMs: Long = 0L
    private var firstPtsUs: Long = C.TIME_UNSET
    private var lastAcceptedPtsUs: Long = C.TIME_UNSET
    private var positionAnchorUs: Long = C.TIME_UNSET
    private var positionReadAtMs: Long = 0L
    private var positionMoved: Boolean = false
    private var leapAtPlayingMs: Long = NO_LEAP
    private var gapCheckedPtsUs: Long = C.TIME_UNSET
    private var lastStepUs: Long = 0L
    private var jumpedAhead: Boolean = false
    private var sampleMimeType: String? = null
    private var iecPacked: Boolean = false
    private var pacingReported: Boolean = false

    fun appliesTo(format: Format?): Boolean {
        return isPassthroughMime(format?.sampleMimeType)
    }

    fun onFormat(format: Format?, nowMs: Long = 0L) {
        sampleMimeType = format?.sampleMimeType
        firstPtsUs = C.TIME_UNSET
        lastAcceptedPtsUs = C.TIME_UNSET
        positionAnchorUs = C.TIME_UNSET
        gapCheckedPtsUs = C.TIME_UNSET
        lastStepUs = 0L
        jumpedAhead = false
        pacingReported = false
        frozenPlayingMs = 0L
        if (playing) {
            playStartedAtMs = nowMs
        }
    }

    /**
     * The own IEC track counts the sound it has played from the first buffer on, so it has to start a new timeline
     * where the stream's time jumps. The limit is Media3's own: a shorter jump would stay in the clock for good here,
     * not only be waited out. Time going back counts only after a jump ahead, which it takes back.
     */
    fun jumpsAt(presentationTimeUs: Long): Boolean {
        if (!iecPacked || presentationTimeUs == C.TIME_UNSET || lastAcceptedPtsUs == C.TIME_UNSET) return false
        val stepUs = presentationTimeUs - lastAcceptedPtsUs
        return isGap(stepUs) || (jumpedAhead && stepUs <= -IEC_GAP_MIN_US)
    }

    fun onJump(presentationTimeUs: Long, nowMs: Long) {
        val stepUs = presentationTimeUs - lastAcceptedPtsUs
        onDiagnosticEvent?.invoke("iec_time_jump mime=$sampleMimeType stepUs=$stepUs atUs=$presentationTimeUs")
        onTimelineReset(nowMs)
        jumpedAhead = stepUs > 0L
    }

    fun setIecPacked(packed: Boolean) {
        iecPacked = packed
    }

    fun onPlay(nowMs: Long) {
        if (playing) return
        playing = true
        playStartedAtMs = nowMs
    }

    fun onPause(nowMs: Long) {
        if (!playing) return
        frozenPlayingMs = playingWallMs(nowMs)
        playing = false
    }

    fun onReset() {
        playing = false
        frozenPlayingMs = 0L
        playStartedAtMs = 0L
        firstPtsUs = C.TIME_UNSET
        lastAcceptedPtsUs = C.TIME_UNSET
        positionAnchorUs = C.TIME_UNSET
        gapCheckedPtsUs = C.TIME_UNSET
        lastStepUs = 0L
        jumpedAhead = false
        pacingReported = false
    }

    fun onTimelineReset(nowMs: Long) {
        firstPtsUs = C.TIME_UNSET
        lastAcceptedPtsUs = C.TIME_UNSET
        positionAnchorUs = C.TIME_UNSET
        gapCheckedPtsUs = C.TIME_UNSET
        lastStepUs = 0L
        jumpedAhead = false
        frozenPlayingMs = 0L
        if (playing) {
            playStartedAtMs = nowMs
        }
    }

    fun shouldAcceptBuffer(presentationTimeUs: Long, nowMs: Long, playbackSpeed: Float): Boolean {
        if (presentationTimeUs == C.TIME_UNSET) return true
        if (firstPtsUs == C.TIME_UNSET) {
            firstPtsUs = presentationTimeUs
            return true
        }
        val speed = normalizeSpeed(playbackSpeed)
        skipGapBefore(presentationTimeUs)
        val aheadUs = presentationTimeUs - firstPtsUs
        val allowedUs = playingWallUs(nowMs, speed) + writeAheadCeilingUs()
        if (aheadUs > allowedUs) {
            if (!pacingReported) {
                pacingReported = true
                onDiagnosticEvent?.invoke(
                    "water_level_pacing_active mime=$sampleMimeType iecPacked=$iecPacked " +
                        "aheadUs=$aheadUs allowedUs=$allowedUs ceilingUs=${writeAheadCeilingUs()}"
                )
            }
            return false
        }
        return true
    }

    /**
     * Sound missing from the stream is not sound written too early. Pacing it by its time would hold the next buffer,
     * and with it the clock and the picture, for as long as the gap is. The film moves on past the gap instead.
     */
    private fun skipGapBefore(presentationTimeUs: Long) {
        if (iecPacked || lastAcceptedPtsUs == C.TIME_UNSET || presentationTimeUs == gapCheckedPtsUs) return
        gapCheckedPtsUs = presentationTimeUs
        val stepUs = presentationTimeUs - lastAcceptedPtsUs
        if (!isGap(stepUs)) return
        val gapUs = stepUs - lastStepUs
        firstPtsUs += gapUs
        if (positionAnchorUs != C.TIME_UNSET) positionAnchorUs += gapUs
        onDiagnosticEvent?.invoke("water_level_gap mime=$sampleMimeType gapUs=$gapUs atUs=$presentationTimeUs")
    }

    private fun isGap(stepUs: Long): Boolean =
        lastStepUs > 0L && stepUs >= (if (iecPacked) IEC_GAP_MIN_US else GAP_MIN_US) &&
            stepUs >= lastStepUs * GAP_MIN_STEPS

    fun onBufferAccepted(presentationTimeUs: Long) {
        if (presentationTimeUs == C.TIME_UNSET) return
        if (lastAcceptedPtsUs != C.TIME_UNSET) {
            val stepUs = presentationTimeUs - lastAcceptedPtsUs
            if (stepUs > 0L && !isGap(stepUs)) lastStepUs = stepUs
        }
        if (firstPtsUs == C.TIME_UNSET) {
            firstPtsUs = presentationTimeUs
        }
        lastAcceptedPtsUs = presentationTimeUs
    }

    fun clampPositionUs(sinkPositionUs: Long, nowMs: Long, playbackSpeed: Float): Long {
        if (sinkPositionUs == C.TIME_UNSET || sinkPositionUs == AudioSink.CURRENT_POSITION_NOT_SET) {
            return sinkPositionUs
        }
        if (positionAnchorUs == C.TIME_UNSET) {
            positionAnchorUs = sinkPositionUs
            positionReadAtMs = nowMs
            positionMoved = false
            leapAtPlayingMs = NO_LEAP
            return sinkPositionUs
        }
        val speed = normalizeSpeed(playbackSpeed)
        noteFirstMove(sinkPositionUs, nowMs, speed)
        val wallCapUs = positionAnchorUs + if (leapAtPlayingMs != NO_LEAP) {
            ((playingWallMs(nowMs) - leapAtPlayingMs) * speed * 1000.0).toLong()
        } else {
            playingWallUs(nowMs, speed) + POSITION_LEAD_SLACK_US
        }
        val writtenCapUs = if (lastAcceptedPtsUs != C.TIME_UNSET) {
            lastAcceptedPtsUs + POSITION_LEAD_SLACK_US
        } else {
            Long.MAX_VALUE
        }
        return min(sinkPositionUs, min(wallCapUs, writtenCapUs))
    }

    /**
     * Some outputs only start once their whole buffer is full and then take all of it at once: the clock stands still
     * and leaps ahead by the buffer, while the sound is only just starting. The film's time runs on from that moment.
     * An output that only reports late can't have played more than the time since play, so it is never taken for one.
     * Nor is a clock beyond the sound written so far: that is a wrong reading, not a buffer taken at once.
     */
    private fun noteFirstMove(sinkPositionUs: Long, nowMs: Long, speed: Float) {
        val sinceReadMs = nowMs - positionReadAtMs
        positionReadAtMs = nowMs
        if (positionMoved || iecPacked || sinkPositionUs <= positionAnchorUs) return
        positionMoved = true
        val stepUs = sinkPositionUs - positionAnchorUs
        if (stepUs < LEAP_MIN_US || sinceReadMs >= LEAP_READ_MAX_MS) return
        if (lastAcceptedPtsUs == C.TIME_UNSET || sinkPositionUs > lastAcceptedPtsUs + POSITION_LEAD_SLACK_US) return
        val waitedUs = playingWallUs(nowMs, speed)
        val leap = stepUs > waitedUs + LEAP_MARGIN_US
        if (leap) leapAtPlayingMs = playingWallMs(nowMs)
        val kind = if (leap) "water_level_leap" else "water_level_leap_unsure"
        onDiagnosticEvent?.invoke("$kind mime=$sampleMimeType stepUs=$stepUs waitedUs=$waitedUs")
    }

    fun writeAheadCeilingUs(): Long {
        if (iecPacked) return IEC_WRITE_AHEAD_US
        return if (sampleMimeType == MimeTypes.AUDIO_TRUEHD) {
            TRUEHD_WRITE_AHEAD_US
        } else {
            MAX_WATER_LEVEL_US
        }
    }

    private fun playingWallMs(nowMs: Long): Long {
        if (!playing) return frozenPlayingMs
        return frozenPlayingMs + (nowMs - playStartedAtMs).coerceAtLeast(0L)
    }

    private fun playingWallUs(nowMs: Long, speed: Float): Long {
        return (playingWallMs(nowMs) * speed * 1000.0).toLong()
    }

    companion object {
        const val MAX_WATER_LEVEL_US = 200_000L
        const val TRUEHD_WRITE_AHEAD_US = 800_000L
        const val IEC_WRITE_AHEAD_US = 1_000_000L
        const val POSITION_LEAD_SLACK_US = 100_000L
        const val LEAP_MIN_US = 300_000L
        /** The player reads the position every few tens of ms; after a longer break a long first step proves nothing. */
        const val LEAP_READ_MAX_MS = 100L
        const val LEAP_MARGIN_US = 50_000L
        private const val NO_LEAP = -1L
        const val GAP_MIN_US = 500_000L
        const val IEC_GAP_MIN_US = 200_000L
        /** Files that carry their sound in long pieces step far each time; a gap is well beyond the usual step. */
        const val GAP_MIN_STEPS = 4

        fun isPassthroughMime(mimeType: String?): Boolean {
            if (mimeType == null) return false
            return mimeType == MimeTypes.AUDIO_AC3 ||
                mimeType == MimeTypes.AUDIO_E_AC3 ||
                mimeType == MimeTypes.AUDIO_E_AC3_JOC ||
                mimeType == MimeTypes.AUDIO_AC4 ||
                mimeType == MimeTypes.AUDIO_TRUEHD ||
                mimeType == MimeTypes.AUDIO_DTS ||
                mimeType == MimeTypes.AUDIO_DTS_HD ||
                mimeType == MimeTypes.AUDIO_DTS_EXPRESS ||
                mimeType == MimeTypes.AUDIO_DTS_X ||
                mimeType.startsWith("audio/vnd.dts")
        }

        fun isHbrMime(mimeType: String?): Boolean {
            if (mimeType == null) return false
            return mimeType == MimeTypes.AUDIO_TRUEHD ||
                mimeType == MimeTypes.AUDIO_DTS_HD ||
                mimeType == MimeTypes.AUDIO_DTS_X ||
                mimeType.startsWith("audio/vnd.dts.hd") ||
                mimeType.startsWith("audio/vnd.dts.uhd")
        }

        private fun normalizeSpeed(speed: Float): Float {
            return speed.takeIf { it > 0f } ?: 1f
        }
    }
}
