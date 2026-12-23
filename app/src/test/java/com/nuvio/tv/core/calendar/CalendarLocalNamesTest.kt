package com.nuvio.tv.core.calendar

import com.nuvio.tv.data.remote.api.TmdbDetailsResponse
import com.nuvio.tv.domain.model.TmdbSettings
import java.time.Duration
import java.time.Instant
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CalendarLocalNamesTest {
    private val now = Instant.parse("2026-10-05T23:00:00Z")

    private fun title(n: Int, inDays: Long? = null) = CalendarTitleRecord(
        key = "series:imdb:tt$n", type = CalendarTitleType.SERIES, ids = CalendarIds(imdb = "tt$n", tmdb = n.toLong()), name = "Show $n",
        sources = inDays?.let {
            mapOf(CalendarSource.TVMAZE to listOf(CalendarEntry(season = 1, episode = 1, airInstantMs = now.plus(Duration.ofDays(it)).toEpochMilli())))
        }.orEmpty()
    )

    private fun language(tag: String?, tmdb: TmdbSettings = TmdbSettings(), system: Locale = Locale.US) = calendarNameLanguage(tmdb, tag, system)

    @Test fun theAppLanguageIsUsedInTmdbForm() {
        assertEquals("es", language("es"))
        assertEquals("es-MX", language("es-419"))
        assertEquals("pt-BR", language("pt-br"))
        assertEquals("zh-TW", language("zh-Hant"))
        assertEquals("he", language("he"))
        assertNull(language("en-AU"))
        assertNull(language(null))
        assertEquals("de-DE", language(null, system = Locale.GERMANY))
    }

    @Test fun tmdbsOwnLanguageCountsOnlyWhileItNamesTitles() {
        val french = TmdbSettings(enabled = true, language = "fr")
        assertEquals("fr", language("es", french))
        assertEquals("es", language("es", french.copy(enabled = false)))
        assertEquals("es", language("es", french.copy(useBasicInfo = false)))
        assertNull(language("es", french.copy(language = "en")))
    }

    @Test fun anUntranslatedOriginalNameIsNotTaken() {
        val show = TmdbDetailsResponse(id = 1, name = "La isla", originalName = "The Island", originalLanguage = "en")
        assertEquals("La isla", calendarLocalName(show, CalendarTitleType.SERIES, "es"))
        val untranslated = show.copy(name = "\u5cf6", originalName = "\u5cf6", originalLanguage = "ja")
        assertNull(calendarLocalName(untranslated, CalendarTitleType.SERIES, "es"))
        assertEquals("\u5cf6", calendarLocalName(untranslated, CalendarTitleType.SERIES, "ja"))
        val spanish = show.copy(name = "La isla", originalName = "La isla", originalLanguage = "es")
        assertEquals("La isla", calendarLocalName(spanish, CalendarTitleType.SERIES, "es-MX"))
        val film = TmdbDetailsResponse(id = 2, title = "El faro", originalTitle = "The Lighthouse", originalLanguage = "en")
        assertEquals("El faro", calendarLocalName(film, CalendarTitleType.MOVIE, "es"))
    }

    @Test fun dueNamesComeSoonestFirst() {
        val later = title(1, inDays = 9)
        val sooner = title(2, inDays = 1)
        val undated = title(3)
        val named = title(4, inDays = 1).withLocalName("Nombre", 4, "es", now.minus(Duration.ofDays(8)))
        val without = title(5, inDays = 3).withLocalName(null, 5, "es", now.minus(Duration.ofDays(8)))
        val all = listOf(undated, later, named, sooner, without)
        assertEquals(listOf(2, 5, 1, 3), calendarLocalNamesWanted(all, "es", now).map { it.ids.tmdb!!.toInt() })
        assertEquals(listOf(2, 5), calendarLocalNamesWanted(all, "es", now, max = 2).map { it.ids.tmdb!!.toInt() })
        assertEquals(5, calendarLocalNamesWanted(all, "fr", now).size)
    }

    @Test fun aChangedLanguageDropsTheOldNames() {
        val named = title(1).withLocalName("Nombre", 1, "es", now)
        assertEquals("Nombre", named.shownName)
        assertEquals("Nombre", listOf(named).withoutOtherLanguageNames("es").single().shownName)
        assertEquals(title(1), listOf(named).withoutOtherLanguageNames(null).single())
        assertEquals("Show 1", listOf(named).withoutOtherLanguageNames("fr").single().shownName)
    }
}
