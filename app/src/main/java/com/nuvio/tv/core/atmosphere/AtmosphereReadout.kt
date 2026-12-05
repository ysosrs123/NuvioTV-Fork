package com.nuvio.tv.core.atmosphere

import java.util.Locale

/** What Home's Atmosphere last decided, kept for the next problem report. */
object AtmosphereReadout {
    @Volatile var budget: AtmosphereBudget? = null
    @Volatile var reducedMotion: Boolean = false
    @Volatile var moving: Boolean? = null
    @Volatile var v2: Boolean = true
    @Volatile var layerRefreshRate: Float? = null
    @Volatile var everyOtherFrame: Boolean = false
    @Volatile var stepScale: Float = 1f
    @Volatile var hot: Boolean = false
    @Volatile var offForSession: Boolean = false
    @Volatile var heatHeadroom: Float = Float.NaN
    @Volatile var thermalStatus: Int = -1

    fun scene(budget: AtmosphereBudget, reducedMotion: Boolean, moving: Boolean?, v2: Boolean) {
        this.budget = budget
        this.reducedMotion = reducedMotion
        this.moving = moving
        this.v2 = v2
        if (moving != true) layerGone()
    }

    fun layer(refreshRate: Float, everyOther: Boolean) {
        layerRefreshRate = refreshRate
        everyOtherFrame = everyOther
        stepScale = 1f
    }

    fun heat(headroom: Float, status: Int) {
        heatHeadroom = headroom
        thermalStatus = status
    }

    /** Home's layer left: what it measured no longer applies. */
    fun layerGone() {
        layerRefreshRate = null
        everyOtherFrame = false
        stepScale = 1f
        hot = false
        heatHeadroom = Float.NaN
        thermalStatus = -1
    }

    fun line(displayRefreshRate: Float?, animatorScale: Float?): String = line(
        displayRefreshRate, animatorScale, budget, reducedMotion, moving, layerRefreshRate, everyOtherFrame, stepScale, hot,
        offForSession, v2, heatHeadroom, thermalStatus
    )

    internal fun line(
        displayRefreshRate: Float?,
        animatorScale: Float?,
        budget: AtmosphereBudget?,
        reducedMotion: Boolean,
        moving: Boolean?,
        layerRefreshRate: Float?,
        everyOther: Boolean,
        stepScale: Float,
        hot: Boolean,
        offForSession: Boolean,
        v2: Boolean = true,
        heatHeadroom: Float = Float.NaN,
        thermalStatus: Int = -1
    ): String {
        val parts = ArrayList<String>()
        parts += "screen " + (displayRefreshRate?.let { hz(it) } ?: "?")
        parts += "animator " + (animatorScale?.let { number(it) } ?: "?")
        parts += "budget " + (budget?.name?.lowercase(Locale.ROOT) ?: "?")
        parts += "moving " + when (moving) {
            null -> if (v2) "no theme" else "not V2"
            true -> "yes"
            false -> if (reducedMotion) "no (animations off)" else "no"
        }
        if (layerRefreshRate != null) {
            parts += "drawn at " + hz(layerRefreshRate) + if (everyOther) " every other frame" else ""
            parts += "effects " + number(stepScale)
        }
        if (heatHeadroom.isFinite() || thermalStatus >= 0) {
            parts += "heat " + (if (heatHeadroom.isFinite()) String.format(Locale.ROOT, "%.2f", heatHeadroom) else "?") +
                " status " + statusName(thermalStatus)
        }
        if (hot) parts += "resting while hot"
        if (offForSession) parts += "off until restart"
        return parts.joinToString(", ")
    }

    private fun statusName(status: Int): String = when (status) {
        0 -> "none"
        1 -> "light"
        2 -> "moderate"
        3 -> "severe"
        4 -> "critical"
        5 -> "emergency"
        6 -> "shutdown"
        else -> "?"
    }

    private fun hz(rate: Float): String = number(rate) + " Hz"

    private fun number(value: Float): String =
        if (value == value.toInt().toFloat()) value.toInt().toString() else String.format(Locale.ROOT, "%.2f", value).trimEnd('0').trimEnd('.')
}
