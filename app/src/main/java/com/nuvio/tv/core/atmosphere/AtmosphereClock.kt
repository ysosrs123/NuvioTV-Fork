package com.nuvio.tv.core.atmosphere

import com.nuvio.tv.domain.model.AtmosphereTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * The time Atmosphere goes by. A pretended date shifts it by whole minutes and keeps running from there;
 * it lives in memory only, so nothing reaches the profile, sync or a backup.
 */
object AtmosphereClock {
    const val DATE_PROPERTY = "debug.arc.atmos.date"

    private val shift = MutableStateFlow(0L)
    val shiftMinutes: StateFlow<Long> get() = shift

    init {
        systemDate()?.let {
            pretend(it)
            runCatching { android.util.Log.i("Atmosphere", "$DATE_PROPERTY: the date is pretended, starting at $it") }
        }
    }

    fun now(real: LocalDateTime = LocalDateTime.now()): LocalDateTime = real.plusMinutes(shift.value)

    fun pretend(moment: LocalDateTime?, real: LocalDateTime = LocalDateTime.now()) {
        shift.value = if (moment == null) 0L else Duration.between(
            real.truncatedTo(ChronoUnit.MINUTES), moment.truncatedTo(ChronoUnit.MINUTES)
        ).toMinutes()
    }

    internal fun parse(text: String?): LocalDateTime? =
        text?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDateTime.parse(it) }.getOrNull() }

    private fun systemDate(): LocalDateTime? = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, DATE_PROPERTY) as? String
    }.getOrNull().let(::parse)
}

/** A moment to show a theme at its most typical: inside its dates for a special day, today otherwise. */
object AtmosphereSamples {
    fun moment(theme: AtmosphereTheme, today: LocalDate): LocalDateTime? = when (theme) {
        AtmosphereTheme.CHRISTMAS -> next(today, 12, 10).atTime(12, 0)
        AtmosphereTheme.NEW_YEAR -> next(today, 12, 31).atTime(20, 0)
        AtmosphereTheme.SPOOKY -> next(today, 10, 28).atTime(12, 0)
        AtmosphereTheme.VALENTINES -> next(today, 2, 14).atTime(12, 0)
        AtmosphereTheme.EASTER -> nextEaster(today).atTime(12, 0)
        AtmosphereTheme.LUNAR_NEW_YEAR -> nextLunarNewYear(today)?.plusDays(2)?.atTime(12, 0)
        else -> null
    }

    /** The moments worth looking at before a release, soonest first. */
    fun moments(today: LocalDate): List<Pair<AtmosphereTheme?, LocalDateTime>> = buildList {
        add(AtmosphereTheme.CHRISTMAS to next(today, 12, 10).atTime(12, 0))
        add(AtmosphereTheme.CHRISTMAS to next(today, 12, 24).atTime(19, 0))
        add(AtmosphereTheme.NEW_YEAR to next(today, 12, 31).atTime(15, 0))
        add(AtmosphereTheme.NEW_YEAR to next(today, 12, 31).atTime(20, 0))
        add(AtmosphereTheme.NEW_YEAR to next(today, 12, 31).atTime(23, 58))
        add(AtmosphereTheme.NEW_YEAR to next(today, 1, 1).atTime(10, 0))
        add(AtmosphereTheme.VALENTINES to next(today, 2, 14).atTime(12, 0))
        nextLunarNewYear(today)?.let {
            add(AtmosphereTheme.LUNAR_NEW_YEAR to it.minusDays(1).atTime(19, 0))
            add(AtmosphereTheme.LUNAR_NEW_YEAR to it.plusDays(5).atTime(12, 0))
        }
        add(AtmosphereTheme.EASTER to nextEaster(today).atTime(12, 0))
        add(AtmosphereTheme.SPOOKY to next(today, 10, 26).atTime(12, 0))
        add(AtmosphereTheme.SPOOKY to next(today, 10, 31).atTime(20, 0))
        add(null to next(today, 3, 15).atTime(12, 0))
    }.sortedBy { it.second }

    private fun next(today: LocalDate, month: Int, day: Int): LocalDate =
        LocalDate.of(today.year, month, day).let { if (it.isBefore(today)) it.plusYears(1) else it }

    private fun nextEaster(today: LocalDate): LocalDate =
        AtmosphereCalendar.easter(today.year).takeIf { !it.isBefore(today) } ?: AtmosphereCalendar.easter(today.year + 1)

    private fun nextLunarNewYear(today: LocalDate): LocalDate? =
        AtmosphereCalendar.lunarNewYear(today.year)?.takeIf { !it.isBefore(today) }
            ?: AtmosphereCalendar.lunarNewYear(today.year + 1)
}
