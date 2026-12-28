package com.nuvio.tv.ui.screens.player

import android.os.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * One start from the press until the film's position moves, with the waits on the way. A film stands on its first
 * picture while the TV settles, a soundbar gets its lead-in or a heavy film loads its cushion.
 */
internal class FilmRun(val t0Ms: Long, private val fromClick: Boolean) {
    private class Wait(val name: String, val fromMs: Long, var toMs: Long = OPEN)

    private val waits = ArrayList<Wait>()
    private var stillAtMs = 0L
    private var stillPositionMs = NONE
    private var lastAtMs = 0L
    private var lastPositionMs = 0L

    var pictureAtMs = NONE
        private set
    var runningAtMs = NONE
        private set

    val done: Boolean get() = pictureAtMs != NONE && runningAtMs != NONE

    fun waitBegan(name: String, nowMs: Long) {
        if (runningAtMs == NONE && waits.none { it.name == name && it.toMs == OPEN }) waits += Wait(name, nowMs)
    }

    fun waitEnded(name: String, nowMs: Long) {
        waits.lastOrNull { it.name == name && it.toMs == OPEN }?.toMs = nowMs
    }

    fun waited(name: String, fromMs: Long, toMs: Long) {
        if (fromMs >= t0Ms && toMs > fromMs) waits += Wait(name, fromMs, toMs)
    }

    fun picture(nowMs: Long) {
        if (pictureAtMs == NONE) pictureAtMs = nowMs
    }

    /** A player is being built: what moved until now was the film before this one. */
    fun playerBuilt() {
        runningAtMs = NONE
        stillPositionMs = NONE
    }

    /** The player stopped before the film ran; the next sample starts a new comparison. */
    fun stoodStill() {
        stillPositionMs = NONE
    }

    /** A position that moves further than the clock is a seek or a correction, not the film running. */
    fun sample(nowMs: Long, positionMs: Long, speed: Float) {
        if (runningAtMs != NONE) return
        val rate = if (speed > 0f) speed else 1f
        val step = positionMs - lastPositionMs
        val jumped = step < 0L || step > (nowMs - lastAtMs) * rate + SLACK_MS
        if (stillPositionMs == NONE || jumped) {
            stillPositionMs = positionMs
            stillAtMs = nowMs
        }
        lastPositionMs = positionMs
        lastAtMs = nowMs
        val moved = positionMs - stillPositionMs
        if (moved >= MOVED_MS) runningAtMs = maxOf(stillAtMs, nowMs - (moved / rate).toLong())
    }

    fun line(): String = buildString {
        append("FILM_RUNNING: from=").append(if (fromClick) "click" else "start")
        append(" pictureMs=").append(pictureAtMs - t0Ms)
        append(" runningMs=").append(runningAtMs - t0Ms)
        append(" waits=[")
        waits.groupBy { it.name }.entries.forEachIndexed { index, (name, parts) ->
            if (index > 0) append(", ")
            append(name).append(' ').append(parts.sumOf { it.lengthAfter(t0Ms) })
            append(" afterPicture ").append(parts.sumOf { it.lengthAfter(pictureAtMs) })
        }
        append(']')
    }

    private fun Wait.lengthAfter(startMs: Long): Long {
        val end = if (toMs == OPEN) runningAtMs else toMs
        return (minOf(end, runningAtMs) - maxOf(fromMs, startMs)).coerceAtLeast(0L)
    }

    companion object {
        const val FRAME_RATE = "frame_rate"
        const val HDR = "hdr"
        const val SOUND = "sound_lead_in"
        const val CUSHION = "cushion"
        const val THUMBNAILS = "thumbnails"
        private const val OPEN = -1L
        private const val NONE = -1L
        private const val MOVED_MS = 200L
        private const val SLACK_MS = 60L

        /** The wait a step of [StartStepTrace] belongs to. */
        fun waitOf(step: String): String? = when (step) {
            "afr_settle", "frame_rate_switch" -> FRAME_RATE
            "hdr_hold" -> HDR
            "thumbnails_hold" -> THUMBNAILS
            else -> null
        }
    }
}

private const val RUN_SAMPLE_MS = 100L
private const val RUN_SAMPLES = 300

/** Follows the position of a film that has just started until it moves, then writes its FILM_RUNNING line. */
internal fun PlayerRuntimeController.watchFilmRun(playing: Boolean) {
    filmRunJob?.cancel()
    filmRunJob = null
    if (userPausedManually) StartSteps.dropRun()
    if (!StartSteps.runPending()) return
    if (!playing) return StartSteps.runStoodStill()
    val player = _exoPlayer ?: return
    filmRunJob = scope.launch {
        repeat(RUN_SAMPLES) {
            if (_exoPlayer !== player) return@launch
            val cushion = (_loadControl as? com.nuvio.tv.core.player.StartCushionControl)?.startCushion
            val line = StartSteps.sampleRun(
                SystemClock.elapsedRealtime(), player.currentPosition, player.playbackParameters.speed,
                cushion?.heldFromMs ?: 0L, cushion?.heldToMs ?: 0L
            )
            if (line != null) {
                playbackAnalyticsDiagnostics.recordRawEventLine(line)
                com.nuvio.tv.core.util.TtffTrace.mirror(line)
            }
            if (!StartSteps.runPending()) return@launch
            delay(RUN_SAMPLE_MS)
        }
        StartSteps.dropRun()
    }
}
