package com.nuvio.tv.ui.v2.atmosphere

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.nuvio.tv.R
import com.nuvio.tv.core.atmosphere.ActiveAtmosphere
import com.nuvio.tv.core.atmosphere.AtmosphereBudget

/** Why a chosen theme shows its colours but nothing moves. */
enum class AtmosphereQuiet { SMALL_DEVICE, ANIMATIONS_OFF, HOT, SLOW_FRAMES }

/**
 * A device too small for the effects comes first: turning animations back on would not change it. Heat stops the
 * sample too, so it comes before slow frames, which only Home gave up for.
 */
internal fun atmosphereQuiet(
    budget: AtmosphereBudget, reducedMotion: Boolean, hot: Boolean, offAfterSlowFrames: Boolean
): AtmosphereQuiet? = when {
    budget == AtmosphereBudget.STATIC -> AtmosphereQuiet.SMALL_DEVICE
    reducedMotion -> AtmosphereQuiet.ANIMATIONS_OFF
    hot -> AtmosphereQuiet.HOT
    offAfterSlowFrames -> AtmosphereQuiet.SLOW_FRAMES
    else -> null
}

@StringRes
internal fun AtmosphereQuiet.textRes(): Int = when (this) {
    AtmosphereQuiet.SMALL_DEVICE -> R.string.atmosphere_quiet_small_device
    AtmosphereQuiet.ANIMATIONS_OFF -> R.string.atmosphere_quiet_animations_off
    AtmosphereQuiet.HOT -> R.string.atmosphere_quiet_hot
    AtmosphereQuiet.SLOW_FRAMES -> R.string.atmosphere_quiet_slow_frames
}

/** The reason [active] does not move: a resolved theme that is not STATIC and still not moving has animations off. */
internal fun atmosphereQuiet(active: ActiveAtmosphere?, hot: Boolean, offAfterSlowFrames: Boolean): AtmosphereQuiet? =
    active?.let { atmosphereQuiet(it.budget, !it.moving && it.budget != AtmosphereBudget.STATIC, hot, offAfterSlowFrames) }

@Composable
internal fun rememberAtmosphereQuiet(active: ActiveAtmosphere?): AtmosphereQuiet? {
    val hot = atmosHot()
    return remember(active, hot) { atmosphereQuiet(active, hot, active?.let { atmosOffForSessionNow(it.theme) } == true) }
}
