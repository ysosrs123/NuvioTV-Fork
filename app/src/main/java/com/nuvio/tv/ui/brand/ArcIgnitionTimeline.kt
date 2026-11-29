package com.nuvio.tv.ui.brand

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** The entrance's time curves and baked strike geometry, kept apart from the drawing so they can be checked alone. */
internal object ArcIgnitionTimeline {
    const val Ignite = 3.7f

    fun smooth(value: Float): Float { val v = max(0f, min(1f, value)); return v * v * (3f - 2f * v) }

    fun charge(clock: Float): Float = smooth((clock - 2.18f) / 1.47f)

    /** Brightness of a strike bolt [tau] seconds after it starts: first stroke, a dip, a restrike, then the afterglow. */
    fun boltLevel(tau: Float): Float = when {
        tau < 0f || tau > BoltSeconds -> 0f
        tau < 0.09f -> 1f
        tau < 0.15f -> 1f + (0.22f - 1f) * ((tau - 0.09f) / 0.06f)
        tau < 0.20f -> 1f
        else -> exp(-(tau - 0.20f) / 0.075f)
    }

    const val BoltSeconds = 0.55f

    class Branch(val startAt: Float, val width: Float, val level: Int, val points: FloatArray) {
        val count: Int get() = points.size / 2
    }

    class Bolt(val delay: Float, val branches: Array<Branch>)

    /** Reads the bolts from the packed resource: stage coordinates, the main channel first in each bolt. */
    fun readBolts(bytes: ByteArray): Array<Bolt> {
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return Array(b.int) {
            val delay = b.float
            Bolt(delay, Array(b.int) {
                val startAt = b.float
                val width = b.float
                val level = b.int
                val points = FloatArray(b.int * 2)
                for (i in points.indices) points[i] = b.float
                Branch(startAt, width, level, points)
            })
        }
    }
}
