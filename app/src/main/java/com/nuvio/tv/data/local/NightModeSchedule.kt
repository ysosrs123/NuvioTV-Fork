package com.nuvio.tv.data.local

import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.TimeZone

const val MINUTES_PER_DAY = 24 * 60
const val NIGHT_SCHEDULE_STEP_MINUTES = 30
const val NIGHT_SCHEDULE_DEFAULT_FROM_MINUTE = 21 * 60
const val NIGHT_SCHEDULE_DEFAULT_UNTIL_MINUTE = 7 * 60

val NIGHT_SCHEDULE_DEFAULT_LEVEL = NightModeLevel.MEDIUM

/** The scheduled levels the viewer can pick; Off would mean no schedule. */
val NIGHT_SCHEDULE_LEVELS = NightModeLevel.entries.filter { it != NightModeLevel.OFF }

data class NightModeSchedule(
    val enabled: Boolean = false,
    val level: NightModeLevel = NIGHT_SCHEDULE_DEFAULT_LEVEL,
    val fromMinute: Int = NIGHT_SCHEDULE_DEFAULT_FROM_MINUTE,
    val untilMinute: Int = NIGHT_SCHEDULE_DEFAULT_UNTIL_MINUTE
) {
    /** From equal to Until has no window, so it counts as off. */
    val isActive: Boolean
        get() = enabled && level != NightModeLevel.OFF && fromMinute != untilMinute
}

/** A moment on the TV's clock in its time zone. */
data class NightClockPoint(val nowMillis: Long, val zone: ZoneId = ZoneId.systemDefault()) {
    private val local = Instant.ofEpochMilli(nowMillis).atZone(zone)
    val minuteOfDay: Int get() = local.hour * 60 + local.minute
    val msIntoMinute: Int get() = local.second * 1000 + local.nano / 1_000_000

    /** Epoch millis of the next time the clock reads [minute] of the day, counted by calendar fields so a DST change does not shift it. */
    fun nextMillisAt(minute: Int): Long {
        val today = local.toLocalDate().atTime(minute / 60, minute % 60).atZone(zone)
        val next = if (today.toInstant().toEpochMilli() > nowMillis) today else local.toLocalDate().plusDays(1).atTime(minute / 60, minute % 60).atZone(zone)
        return next.toInstant().toEpochMilli()
    }

    companion object {
        fun at(nowMillis: Long): NightClockPoint = NightClockPoint(nowMillis)
    }
}

fun isInsideNightWindow(minuteOfDay: Int, fromMinute: Int, untilMinute: Int): Boolean = when {
    fromMinute == untilMinute -> false
    fromMinute < untilMinute -> minuteOfDay in fromMinute until untilMinute
    else -> minuteOfDay >= fromMinute || minuteOfDay < untilMinute
}

/** Epoch millis at which the window that contains [clock] ends, or null when [clock] is outside it. */
fun nightWindowEndMillis(schedule: NightModeSchedule, clock: NightClockPoint): Long? {
    if (!schedule.isActive) return null
    if (!isInsideNightWindow(clock.minuteOfDay, schedule.fromMinute, schedule.untilMinute)) return null
    return clock.nextMillisAt(schedule.untilMinute)
}

/** A hand-set level holds until the window it was set in ends. A hold further away than a day comes from a clock that was wrong and is dropped. */
fun nightOverrideHolds(override: NightModeLevel?, overrideUntilMillis: Long, nowMillis: Long): Boolean =
    override != null && nowMillis < overrideUntilMillis && overrideUntilMillis - nowMillis <= MILLIS_PER_DAY

private const val MILLIS_PER_DAY = MINUTES_PER_DAY * 60_000L

data class NightModeResolution(
    val level: NightModeLevel,
    /** Minute of the day the schedule switches off, set only while the schedule is the reason night mode is on. */
    val scheduleUntilMinute: Int?
)

fun resolveNightMode(
    base: NightModeLevel,
    schedule: NightModeSchedule,
    override: NightModeLevel?,
    overrideUntilMillis: Long,
    clock: NightClockPoint
): NightModeResolution {
    if (nightWindowEndMillis(schedule, clock) == null) return NightModeResolution(base, null)
    if (nightOverrideHolds(override, overrideUntilMillis, clock.nowMillis)) {
        return NightModeResolution(override ?: base, null)
    }
    if (schedule.level.ordinal <= base.ordinal) return NightModeResolution(base, null)
    return NightModeResolution(schedule.level, schedule.untilMinute)
}

/** True when a level picked by hand should hold until the window ends: the schedule is raising the level, or an earlier hand pick still holds. */
fun nightPickStartsHold(
    base: NightModeLevel,
    schedule: NightModeSchedule,
    override: NightModeLevel?,
    overrideUntilMillis: Long,
    clock: NightClockPoint
): Boolean {
    if (nightWindowEndMillis(schedule, clock) == null) return false
    return nightOverrideHolds(override, overrideUntilMillis, clock.nowMillis) || schedule.level.ordinal > base.ordinal
}

/** Delay in ms until the clock next shows a new minute. */
fun msToNextMinute(clock: NightClockPoint): Long = 60_000L - clock.msIntoMinute

fun nightScheduleTimeChoices(): List<Int> =
    (0 until MINUTES_PER_DAY step NIGHT_SCHEDULE_STEP_MINUTES).toList()

/** A stored time snapped to the 30 minute list, so it matches an entry in the picker. */
fun snapNightScheduleMinute(minute: Int): Int {
    val clamped = minute.coerceIn(0, MINUTES_PER_DAY - 1)
    return clamped / NIGHT_SCHEDULE_STEP_MINUTES * NIGHT_SCHEDULE_STEP_MINUTES
}

/** [pattern] comes from the device's best pattern for the locale, in the 12 or 24 hour clock the TV uses. */
fun formatNightScheduleTime(minute: Int, pattern: String, locale: Locale): String {
    val format = SimpleDateFormat(pattern, locale)
    format.timeZone = TimeZone.getTimeZone("UTC")
    return format.format(Date(minute * 60_000L))
}
