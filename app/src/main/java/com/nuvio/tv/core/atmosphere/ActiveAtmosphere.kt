package com.nuvio.tv.core.atmosphere

import com.nuvio.tv.domain.model.AtmosphereAmount
import com.nuvio.tv.domain.model.AtmosphereMode
import com.nuvio.tv.domain.model.AtmosphereSettings
import com.nuvio.tv.domain.model.AtmosphereTheme
import java.time.LocalDateTime

/** How much the box may draw. STATIC keeps the greeting, decorations and grade and moves nothing. */
enum class AtmosphereBudget { STATIC, PERFORMANCE, ENHANCED, MAXIMUM }

data class AtmosphereSurroundings(
    val v2Interface: Boolean,
    val budget: AtmosphereBudget,
    val reducedMotion: Boolean,
    val calmDisplay: Boolean,
    val introAnimation: Boolean,
    val introSound: Boolean,
    val southern: Boolean,
    /** False on a box too small to hold a background's decoded layers. */
    val roomForBackgroundSound: Boolean = true
)

data class ActiveAtmosphere(
    val theme: AtmosphereTheme,
    val strong: Boolean,
    val phase: AtmospherePhase,
    val budget: AtmosphereBudget,
    /** Share of the budget's piece counts to draw, 0 when nothing moves. */
    val density: Float,
    val southern: Boolean,
    val greeting: Boolean,
    val avatarDecorations: Boolean,
    val opening: Boolean,
    val openingSound: Boolean,
    val momentSounds: Boolean,
    val backgroundSound: Boolean,
    val lessFlashing: Boolean,
    /** How often strikes and other rare moments come, from Amount of effects alone. */
    val pace: Float = 1f
) {
    val moving: Boolean get() = density > 0f
}

object AtmosphereResolver {
    fun resolve(settings: AtmosphereSettings, now: LocalDateTime, around: AtmosphereSurroundings): ActiveAtmosphere? {
        if (!around.v2Interface) return null
        var datedToday = true
        val day = when (settings.mode) {
            AtmosphereMode.OFF -> return null
            AtmosphereMode.ALWAYS ->
                AtmosphereCalendar.specialDays(now).firstOrNull { it.theme == settings.alwaysTheme }
                    ?: AtmosphereDay(settings.alwaysTheme).also { datedToday = false }
            AtmosphereMode.SPECIAL_DAYS ->
                AtmosphereCalendar.specialDays(now).firstOrNull { it.theme !in settings.skippedSpecialDays } ?: return null
        }
        val moving = around.budget != AtmosphereBudget.STATIC && !around.reducedMotion
        val opening = around.introAnimation && moving
        return ActiveAtmosphere(
            theme = day.theme,
            strong = day.strong,
            phase = day.phase,
            budget = around.budget,
            density = if (moving) density(settings.amount) * room(around.budget) else 0f,
            southern = around.southern,
            greeting = settings.greeting && day.theme.specialDay && datedToday,
            avatarDecorations = settings.avatarDecorations,
            opening = opening,
            openingSound = opening && around.introSound && settings.openingSound,
            momentSounds = moving && around.introSound && settings.momentSounds,
            backgroundSound = moving && settings.backgroundSound && around.roomForBackgroundSound,
            lessFlashing = settings.lessFlashing || around.calmDisplay,
            pace = pace(settings.amount)
        )
    }

    /** The lightest boxes draw a smaller share of their own piece counts. */
    fun room(budget: AtmosphereBudget): Float = if (budget == AtmosphereBudget.PERFORMANCE) PERFORMANCE_ROOM else 1f

    const val PERFORMANCE_ROOM = 0.7f

    fun density(amount: AtmosphereAmount): Float = when (amount) {
        AtmosphereAmount.LESS -> 0.45f
        AtmosphereAmount.NORMAL -> 0.75f
        AtmosphereAmount.MORE -> 1f
    }

    fun pace(amount: AtmosphereAmount): Float = when (amount) {
        AtmosphereAmount.LESS -> 0.55f
        AtmosphereAmount.NORMAL -> 1f
        AtmosphereAmount.MORE -> 1.7f
    }
}
