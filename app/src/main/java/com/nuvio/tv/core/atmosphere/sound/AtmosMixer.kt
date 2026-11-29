package com.nuvio.tv.core.atmosphere.sound

import java.nio.ShortBuffer
import kotlin.math.min
import kotlin.math.pow

/** Stereo 16-bit sound at 48 kHz. A layer's [frames] are exactly one period, so it loops without a join. */
class AtmosPcm(val data: ShortBuffer, val frames: Int)

/**
 * Adds looping layers and one-shots into one stereo stream. Every level moves in a straight ramp, so nothing
 * clicks, and the master ramp is how the whole thing goes quiet. Used from one thread.
 */
class AtmosMixer(private val rate: Int = RATE) {
    private class Voice(val key: String?, val pcm: AtmosPcm, var position: Int, var gain: Float, var target: Float, var step: Float) {
        val data: ShortBuffer = pcm.data.duplicate()
        val loop: Boolean get() = key != null
    }

    private val voices = ArrayList<Voice>()
    private var master = 0f
    private var masterTarget = 0f
    private var masterStep = 0f
    private var scratch = ShortArray(0)
    private var sum = FloatArray(0)
    private var envelope = FloatArray(0)

    val silent: Boolean get() = master <= 0f && masterTarget <= 0f
    val empty: Boolean get() = voices.isEmpty()
    val layerCount: Int get() = voices.count { it.loop }
    val oneShotCount: Int get() = voices.count { !it.loop }

    fun hasLayer(key: String): Boolean = voices.any { it.key == key }

    fun setMaster(target: Float, seconds: Float) {
        masterTarget = target.coerceIn(0f, 1f)
        if (seconds <= 0f) master = masterTarget else masterStep = 1f / (seconds * rate)
    }

    /** Starts a layer from silence, or moves one that is playing to a new level. */
    fun layer(key: String, pcm: AtmosPcm, level: Float, seconds: Float, startFrame: Int = 0) {
        if (pcm.frames <= 0) return
        val step = if (seconds <= 0f) Float.MAX_VALUE else 1f / (seconds * rate)
        val playing = voices.firstOrNull { it.key == key }
        if (playing != null) {
            playing.target = level
            playing.step = step
            return
        }
        voices += Voice(key, pcm, startFrame.mod(pcm.frames), if (seconds <= 0f) level else 0f, level, step)
    }

    /** Fades away every layer that is not in [keys]. */
    fun keepLayers(keys: Set<String>, seconds: Float) {
        val step = if (seconds <= 0f) Float.MAX_VALUE else 1f / (seconds * rate)
        for (voice in voices) {
            if (voice.loop && voice.key !in keys) {
                voice.target = 0f
                voice.step = step
            }
        }
    }

    fun play(pcm: AtmosPcm, level: Float, delayFrames: Int = 0) {
        if (pcm.frames <= 0) return
        voices += Voice(null, pcm, -delayFrames.coerceAtLeast(0), level, level, 0f)
    }

    fun clear() {
        voices.clear()
    }

    /** Writes [frames] stereo frames to the start of [out]. */
    fun mix(out: ShortArray, frames: Int) {
        if (sum.size < frames * 2) {
            sum = FloatArray(frames * 2)
            scratch = ShortArray(frames * 2)
            envelope = FloatArray(frames)
        }
        sum.fill(0f, 0, frames * 2)
        for (i in 0 until frames) {
            if (master < masterTarget) master = min(masterTarget, master + masterStep)
            else if (master > masterTarget) master = (master - masterStep).coerceAtLeast(masterTarget)
            envelope[i] = master
        }
        val each = voices.iterator()
        while (each.hasNext()) {
            val voice = each.next()
            if (!add(voice, frames)) each.remove()
        }
        for (i in 0 until frames * 2) {
            val v = sum[i]
            out[i] = (if (v > 32767f) 32767f else if (v < -32768f) -32768f else v).toInt().toShort()
        }
    }

    private fun add(voice: Voice, frames: Int): Boolean {
        var done = 0
        while (done < frames) {
            if (voice.position < 0) {
                val wait = min(-voice.position, frames - done)
                voice.position += wait
                done += wait
                continue
            }
            val left = voice.pcm.frames - voice.position
            if (left <= 0) {
                if (!voice.loop) return false
                voice.position = 0
                continue
            }
            val n = min(left, frames - done)
            voice.data.position(voice.position * 2)
            voice.data.get(scratch, 0, n * 2)
            var gain = voice.gain
            val target = voice.target
            val step = voice.step
            for (i in 0 until n) {
                if (gain < target) gain = min(target, gain + step) else if (gain > target) gain = (gain - step).coerceAtLeast(target)
                val g = gain * envelope[done + i]
                sum[(done + i) * 2] += scratch[i * 2] * g
                sum[(done + i) * 2 + 1] += scratch[i * 2 + 1] * g
            }
            voice.gain = gain
            voice.position += n
            done += n
        }
        if (voice.loop) return voice.gain > 0f || voice.target > 0f
        return voice.position < voice.pcm.frames
    }

    companion object {
        const val RATE = 48_000

        fun level(gainDb: Float): Float = 10f.pow(gainDb / 20f)
    }
}
