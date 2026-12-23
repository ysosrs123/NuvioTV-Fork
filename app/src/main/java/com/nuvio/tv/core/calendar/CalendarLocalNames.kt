package com.nuvio.tv.core.calendar

import com.nuvio.tv.data.remote.api.TmdbDetailsResponse
import com.nuvio.tv.domain.model.TmdbSettings
import java.time.Duration
import java.time.Instant
import java.util.Locale
import kotlin.math.abs

val CALENDAR_NAME_REFRESH: Duration = Duration.ofDays(30)
val CALENDAR_NAME_MISSING_RECHECK: Duration = Duration.ofDays(7)
const val CALENDAR_NAME_FETCH_MAX = 60
const val CALENDAR_NAME_FAILURES_MAX = 3

/**
 * TMDB's own language setting when it names titles elsewhere in the app, the app's language otherwise. Null for
 * English.
 */
fun calendarNameLanguage(tmdb: TmdbSettings, appTag: String?, systemLocale: Locale = Locale.getDefault()): String? {
    val tag = tmdb.language.takeIf { tmdb.enabled && tmdb.useBasicInfo && it.isNotBlank() } ?: appTag?.takeIf(String::isNotBlank)
    val locale = tag?.let { Locale.forLanguageTag(it.trim().replace('_', '-')) } ?: systemLocale
    val language = when (val code = locale.language.lowercase(Locale.US)) {
        "", "und", "en" -> return null
        "iw" -> "he"
        "in" -> "id"
        "ji" -> "yi"
        else -> code
    }
    val region = when {
        language == "es" && locale.country == "419" -> "MX"
        locale.country.length == 2 -> locale.country.uppercase(Locale.US)
        language == "zh" && locale.script == "Hant" -> "TW"
        language == "zh" -> "CN"
        else -> return language
    }
    return "$language-$region"
}

/**
 * TMDB answers with the original name when it has no translation. That is only right for a title made in [language];
 * for any other the name the Calendar already has reads better.
 */
fun calendarLocalName(details: TmdbDetailsResponse, type: CalendarTitleType, language: String): String? {
    val film = type == CalendarTitleType.MOVIE
    val name = (if (film) details.title else details.name)?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val original = (if (film) details.originalTitle else details.originalName)?.trim()
    return name.takeIf { it != original || details.originalLanguage.sameLanguageAs(language) }
}

private fun String?.sameLanguageAs(tag: String): Boolean {
    fun base(code: String) = code.substringBefore('-').lowercase(Locale.US).let { if (it == "nb") "no" else it }
    return this != null && base(this) == base(tag)
}

/** Titles whose name is due in [language], dated ones first and the soonest release before the rest. */
fun calendarLocalNamesWanted(
    titles: List<CalendarTitleRecord>,
    language: String,
    now: Instant,
    max: Int = CALENDAR_NAME_FETCH_MAX
): List<CalendarTitleRecord> {
    val nowMs = now.toEpochMilli()
    return titles.asSequence()
        .filter { it.ids.tmdb != null || it.ids.imdb != null }
        .filter { title ->
            val wait = if (title.localName == null) CALENDAR_NAME_MISSING_RECHECK else CALENDAR_NAME_REFRESH
            title.localNameLanguage != language || nowMs - title.localNameCheckedAtMs >= wait.toMillis()
        }
        .sortedBy { title -> title.entries.mapNotNull { it.sortInstant()?.toEpochMilli() }.minOfOrNull { abs(it - nowMs) } ?: Long.MAX_VALUE }
        .take(max)
        .toList()
}

/** Names saved for another language go at once, so a changed language never shows the old one. */
fun List<CalendarTitleRecord>.withoutOtherLanguageNames(language: String?): List<CalendarTitleRecord> =
    if (all { it.localNameLanguage == null || it.localNameLanguage == language }) this else map { title ->
        if (title.localNameLanguage == null || title.localNameLanguage == language) title
        else title.copy(localName = null, localNameLanguage = null, localNameCheckedAtMs = 0L)
    }

fun CalendarTitleRecord.withLocalName(name: String?, tmdbId: Long?, language: String, now: Instant): CalendarTitleRecord = copy(
    ids = if (ids.tmdb == null && tmdbId != null) ids.copy(tmdb = tmdbId) else ids,
    localName = name,
    localNameLanguage = language,
    localNameCheckedAtMs = now.toEpochMilli()
)
