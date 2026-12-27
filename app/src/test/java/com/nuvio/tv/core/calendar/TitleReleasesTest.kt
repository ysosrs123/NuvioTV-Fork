package com.nuvio.tv.core.calendar

import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.ui.screens.detail.releaseBeforeDetails
import com.nuvio.tv.ui.screens.detail.titleIsAwaited
import io.mockk.every
import io.mockk.mockk
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleReleasesTest {
    private val today = LocalDate.of(2026, 12, 26)

    @Test
    fun `cinema and home dates come from the film's entries`() {
        val entries = listOf(
            CalendarEntry(kind = CalendarEntryKind.MOVIE_THEATRICAL, airDate = "2026-11-25"),
            CalendarEntry(kind = CalendarEntryKind.MOVIE_DIGITAL, airDate = "2027-02-12")
        )
        assertEquals(FilmReleaseDates(LocalDate.of(2026, 11, 25), LocalDate.of(2027, 2, 12)), filmReleaseDates(entries))
        assertTrue(filmReleaseDates(emptyList()).isEmpty)
    }

    @Test
    fun `a home date is out from its own day`() {
        assertEquals(FilmHomeRelease.OUT, FilmReleaseDates(home = today).homeRelease(today))
        assertEquals(FilmHomeRelease.COMING, FilmReleaseDates(home = today.plusDays(1)).homeRelease(today))
    }

    @Test
    fun `a missing home date is only awaited while the film is new`() {
        assertEquals(FilmHomeRelease.NOT_KNOWN, FilmReleaseDates(cinema = today.minusDays(8)).homeRelease(today))
        assertEquals(FilmHomeRelease.NOT_KNOWN, FilmReleaseDates(cinema = today.plusDays(90)).homeRelease(today))
        assertNull(FilmReleaseDates(cinema = today.minusDays(300)).homeRelease(today))
        assertNull(FilmReleaseDates().homeRelease(today))
    }

    @Test
    fun `dates matter for films of this year, last year and later`() {
        assertEquals(true, filmDatesMatter("2025-01-03T00:00:00.000Z", null, today))
        assertEquals(true, filmDatesMatter(null, "2027", today))
        assertEquals(false, filmDatesMatter(null, "1999", today))
        assertNull(filmDatesMatter(null, " ", today))
    }

    @Test
    fun `the bell is offered while something is to come`() {
        assertTrue(titleIsAwaited(series = false, status = "Released", home = FilmHomeRelease.COMING))
        assertTrue(titleIsAwaited(series = false, status = "Released", home = FilmHomeRelease.NOT_KNOWN))
        assertFalse(titleIsAwaited(series = false, status = "Planned", home = FilmHomeRelease.OUT))
        assertTrue(titleIsAwaited(series = false, status = "Post Production", home = null))
        assertFalse(titleIsAwaited(series = false, status = "Released", home = null))
        assertTrue(titleIsAwaited(series = true, status = "Returning Series", home = null))
        assertFalse(titleIsAwaited(series = true, status = "Ended", home = null))
        assertFalse(titleIsAwaited(series = true, status = null, home = null))
    }

    @Test
    fun `the page before its details already keeps room for the dates of a new film`() {
        fun title(kind: ContentType, year: String?, contentId: String = "tt0111161") = mockk<Meta> {
            every { id } returns contentId
            every { imdbId } returns null
            every { type } returns kind
            every { released } returns null
            every { releaseInfo } returns year
        }
        assertEquals(true, releaseBeforeDetails(title(ContentType.MOVIE, "2026"), showDates = true, today = today).datesLine)
        assertEquals(false, releaseBeforeDetails(title(ContentType.MOVIE, "2026"), showDates = false, today = today).datesLine)
        assertEquals(false, releaseBeforeDetails(title(ContentType.MOVIE, "1999"), showDates = true, today = today).datesLine)
        assertEquals(false, releaseBeforeDetails(title(ContentType.MOVIE, null), showDates = true, today = today).datesLine)
        assertEquals(false, releaseBeforeDetails(title(ContentType.SERIES, "2026"), showDates = true, today = today).datesLine)
        assertEquals(false, releaseBeforeDetails(title(ContentType.MOVIE, "2026", contentId = "myaddon:film1"), showDates = true, today = today).datesLine)
    }

    @Test
    fun `a film nobody can look up keeps no empty line`() {
        fun title(contentId: String, imdb: String?) = mockk<Meta> {
            every { id } returns contentId
            every { imdbId } returns imdb
            every { type } returns ContentType.MOVIE
            every { released } returns null
            every { releaseInfo } returns "2026"
        }
        assertEquals(false, releaseBeforeDetails(title("own:film", null), showDates = true, today = today).datesLine)
        assertEquals(true, releaseBeforeDetails(title("own:film", "tt1"), showDates = true, today = today).datesLine)
        assertEquals(true, releaseBeforeDetails(title("tmdb:12", null), showDates = true, today = today).datesLine)
    }
}
