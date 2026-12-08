package com.nuvio.tv.ui.v2.atmosphere

import android.app.ActivityManager
import android.content.Context
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.R
import com.nuvio.tv.core.atmosphere.ActiveAtmosphere
import com.nuvio.tv.core.atmosphere.AtmosphereBudget
import com.nuvio.tv.core.atmosphere.AtmosphereCalendar
import com.nuvio.tv.core.atmosphere.AtmosphereClock
import com.nuvio.tv.core.atmosphere.AtmospherePhase
import com.nuvio.tv.core.atmosphere.AtmosphereReadout
import com.nuvio.tv.core.atmosphere.AtmosphereResolver
import com.nuvio.tv.core.atmosphere.AtmosphereSurroundings
import com.nuvio.tv.core.atmosphere.motion.AtmosMotions
import com.nuvio.tv.core.atmosphere.sound.AtmosSoundRoom
import com.nuvio.tv.core.image.HomeLoadLevel
import com.nuvio.tv.domain.model.AtmosphereMode
import com.nuvio.tv.domain.model.AtmosphereSettings
import com.nuvio.tv.domain.model.AtmosphereTheme
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.quality.LocalVisualQuality
import com.nuvio.tv.ui.v2.quality.VisualQualityTier
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

data class AtmosphereScene(val active: ActiveAtmosphere, val profileName: String)

val LocalAtmosphere = compositionLocalOf<AtmosphereScene?> { null }

/** The active profile's stored settings once they are read, also while nothing is active; null until then. */
val LocalAtmosphereSettings = compositionLocalOf<AtmosphereSettings?> { null }

/** True while a theme is being tried on Home: Home holds its trailers back so the theme can be seen. */
val LocalAtmosphereTrying = compositionLocalOf { false }

internal fun atmosphereBudget(tier: VisualQualityTier, loadLevel: HomeLoadLevel): AtmosphereBudget = when {
    loadLevel == HomeLoadLevel.Small -> AtmosphereBudget.STATIC
    tier == VisualQualityTier.MAXIMUM -> AtmosphereBudget.MAXIMUM
    tier == VisualQualityTier.ENHANCED -> AtmosphereBudget.ENHANCED
    else -> AtmosphereBudget.PERFORMANCE
}

@StringRes
internal fun atmosphereGreetingRes(theme: AtmosphereTheme, phase: AtmospherePhase): Int? = when (theme) {
    AtmosphereTheme.CHRISTMAS -> R.string.atmosphere_greeting_christmas
    AtmosphereTheme.NEW_YEAR ->
        if (phase == AtmospherePhase.NEW_YEAR_EVE || phase == AtmospherePhase.NEW_YEAR_COUNTDOWN) R.string.atmosphere_greeting_new_year_eve
        else R.string.atmosphere_greeting_new_year
    AtmosphereTheme.SPOOKY -> R.string.atmosphere_greeting_spooky
    AtmosphereTheme.LUNAR_NEW_YEAR -> R.string.atmosphere_greeting_lunar_new_year
    AtmosphereTheme.VALENTINES -> R.string.atmosphere_greeting_valentines
    AtmosphereTheme.EASTER -> R.string.atmosphere_greeting_easter
    else -> null
}

/** The hour is enough for every date rule but the midnight show, so the first hour of the year keeps its minutes. */
internal fun atmosphereClock(now: LocalDateTime): LocalDateTime {
    val minute = now.withSecond(0).withNano(0)
    val firstHour = now.monthValue == 1 && now.dayOfMonth == 1 && now.hour == 0
    return if (firstHour) minute else minute.withMinute(0)
}

private fun currentHour(): LocalDateTime = atmosphereClock(AtmosphereClock.now())

internal fun Context.roomForBackgroundSound(): Boolean = runCatching {
    val info = ActivityManager.MemoryInfo()
    (getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
    AtmosSoundRoom.layersAllowed(info.totalMem)
}.getOrDefault(AtmosSoundRoom.layersAllowed(0L))

private fun Context.animationsRemoved(): Boolean =
    Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

private fun Context.highContrastText(): Boolean =
    Settings.Secure.getInt(contentResolver, "high_text_contrast_enabled", 0) == 1

@Composable
fun rememberAtmosphere(settings: AtmosphereSettings, profileName: String?, at: LocalDateTime? = null): AtmosphereScene? {
    val appearance = LocalV2Appearance.current
    val tier = LocalVisualQuality.current.tier
    val context = LocalContext.current
    val pretended by AtmosphereClock.shiftMinutes.collectAsState()
    val clock by produceState(currentHour(), settings.mode, pretended) {
        value = currentHour()
        while (settings.mode != AtmosphereMode.OFF) {
            value = currentHour()
            delay(60_000L - (System.currentTimeMillis() % 60_000L) + 50L)
        }
    }
    val hour = at ?: clock
    return remember(settings, hour, appearance?.introAnimationEnabled, appearance?.introSoundEnabled, tier, profileName) {
        val around = AtmosphereSurroundings(
            v2Interface = appearance != null,
            budget = atmosphereBudget(tier, HomeLoadLevel.current),
            reducedMotion = context.animationsRemoved(),
            calmDisplay = context.highContrastText(),
            introAnimation = appearance?.introAnimationEnabled == true,
            introSound = appearance?.introSoundEnabled == true,
            southern = AtmosphereCalendar.southern(ZoneId.systemDefault(), Locale.getDefault().country),
            roomForBackgroundSound = context.roomForBackgroundSound()
        )
        val active = AtmosphereResolver.resolve(settings, hour, around)?.takeIf { AtmosMotions.has(it.theme) }
        if (at == null) AtmosphereReadout.scene(around.budget, around.reducedMotion, active?.moving, around.v2Interface)
        active?.let { AtmosphereScene(it, profileName.orEmpty()) }
    }
}
