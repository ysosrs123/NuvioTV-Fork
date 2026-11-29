package com.nuvio.tv.core.atmosphere

import com.nuvio.tv.core.scout.scoutEaster
import com.nuvio.tv.domain.model.AtmosphereTheme
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

enum class AtmospherePhase { NORMAL, NEW_YEAR_EVE, NEW_YEAR_COUNTDOWN, NEW_YEAR_DAY, NEW_YEAR_MIDNIGHT }

data class AtmosphereDay(
    val theme: AtmosphereTheme,
    val strong: Boolean = false,
    val phase: AtmospherePhase = AtmospherePhase.NORMAL
)

object AtmosphereCalendar {
    private const val EVENING_HOUR = 18
    const val MIDNIGHT_SHOW_MINUTES = 15

    private val lunarNewYears = listOf(
        LocalDate.of(2025, 1, 29),
        LocalDate.of(2026, 2, 17),
        LocalDate.of(2027, 2, 6),
        LocalDate.of(2028, 1, 26),
        LocalDate.of(2029, 2, 13),
        LocalDate.of(2030, 2, 3),
        LocalDate.of(2031, 1, 23),
        LocalDate.of(2032, 2, 11),
        LocalDate.of(2033, 1, 31),
        LocalDate.of(2034, 2, 19),
        LocalDate.of(2035, 2, 8)
    ).associateBy { it.year }

    fun lunarNewYear(year: Int): LocalDate? = lunarNewYears[year]

    fun easter(year: Int): LocalDate = scoutEaster(year)

    /** Every special day that covers this moment, the shortest occasion first. */
    fun specialDays(now: LocalDateTime): List<AtmosphereDay> {
        val today = now.toLocalDate()
        val year = today.year
        val evening = now.hour >= EVENING_HOUR
        val days = ArrayList<AtmosphereDay>(2)

        if (today.monthValue == 12 && today.dayOfMonth == 31) {
            days += AtmosphereDay(
                AtmosphereTheme.NEW_YEAR,
                phase = if (evening) AtmospherePhase.NEW_YEAR_COUNTDOWN else AtmospherePhase.NEW_YEAR_EVE
            )
        }
        if (today.monthValue == 1 && today.dayOfMonth == 1) {
            val show = now.hour == 0 && now.minute < MIDNIGHT_SHOW_MINUTES
            days += AtmosphereDay(
                AtmosphereTheme.NEW_YEAR,
                strong = show,
                phase = if (show) AtmospherePhase.NEW_YEAR_MIDNIGHT else AtmospherePhase.NEW_YEAR_DAY
            )
        }
        if (today.monthValue == 2 && today.dayOfMonth in 13..14) {
            days += AtmosphereDay(AtmosphereTheme.VALENTINES)
        }
        val easter = easter(year)
        if (today in easter.minusDays(2)..easter.plusDays(1)) {
            days += AtmosphereDay(AtmosphereTheme.EASTER)
        }
        if (today.monthValue == 10 && today.dayOfMonth in 24..31) {
            days += AtmosphereDay(AtmosphereTheme.SPOOKY, strong = today.dayOfMonth == 31 && evening)
        }
        lunarNewYear(year)?.let { first ->
            if (today in first.minusDays(1)..first.plusDays(14)) {
                days += AtmosphereDay(AtmosphereTheme.LUNAR_NEW_YEAR, strong = today <= first)
            }
        }
        if (today.monthValue == 12 && today.dayOfMonth in 1..26) {
            days += AtmosphereDay(AtmosphereTheme.CHRISTMAS, strong = today.dayOfMonth in 24..25)
        }
        return days
    }

    /** The time zone says where the box is; many boxes keep a US locale wherever they are. */
    fun southern(zone: ZoneId, country: String): Boolean {
        val id = zone.id
        if (southernZonePrefixes.any { id.startsWith(it) } || id in southernZones) return true
        val placed = id.contains('/') && !id.startsWith("Etc/")
        return !placed && country.uppercase() in southernCountries
    }

    private val southernZonePrefixes = listOf("Australia/", "Antarctica/", "America/Argentina/")

    private val southernZones = setOf(
        "Pacific/Auckland", "Pacific/Chatham", "Pacific/Fiji", "Pacific/Tongatapu", "Pacific/Apia",
        "Pacific/Noumea", "Pacific/Efate", "Pacific/Port_Moresby", "Pacific/Guadalcanal", "Pacific/Norfolk",
        "Pacific/Tahiti", "Pacific/Rarotonga", "Pacific/Easter", "Pacific/Pago_Pago", "Pacific/Niue",
        "America/Sao_Paulo", "America/Bahia", "America/Campo_Grande", "America/Cuiaba", "America/Porto_Velho",
        "America/Rio_Branco", "America/Maceio", "America/Recife", "America/Araguaina",
        "America/Buenos_Aires", "America/Santiago", "America/Punta_Arenas", "America/Montevideo",
        "America/Asuncion", "America/La_Paz", "America/Lima",
        "Africa/Johannesburg", "Africa/Maputo", "Africa/Harare", "Africa/Windhoek", "Africa/Gaborone",
        "Africa/Lusaka", "Africa/Maseru", "Africa/Mbabane", "Africa/Blantyre", "Africa/Luanda",
        "Africa/Lubumbashi", "Africa/Dar_es_Salaam",
        "Indian/Mauritius", "Indian/Reunion", "Indian/Antananarivo",
        "Atlantic/Stanley", "Atlantic/St_Helena", "NZ", "NZ-CHAT"
    )

    private val southernCountries = setOf(
        "AU", "NZ", "ZA", "AR", "CL", "UY", "PY", "BO", "PE", "BR", "FJ", "PG", "NA", "BW", "ZW", "MZ", "ZM",
        "MG", "MU", "LS", "SZ", "AO", "MW", "TZ", "TO", "WS", "NC", "VU"
    )
}
