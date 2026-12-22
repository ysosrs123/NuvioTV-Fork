package com.nuvio.tv.core.calendar

import com.nuvio.tv.ui.screens.home.calendarTitlesShownInComingUp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ComingUpFilterTest {
    private fun title(id: String, vararg origins: CalendarOrigin, type: CalendarTitleType = CalendarTitleType.SERIES) =
        CalendarTitleRecord(
            key = "${if (type == CalendarTitleType.MOVIE) "movie" else "series"}:imdb:$id",
            type = type,
            ids = CalendarIds(imdb = id),
            origins = origins.toSet()
        )

    private val watching = title("tt1", CalendarOrigin.SIMKL_WATCHING)
    private val onHold = title("tt2", CalendarOrigin.SIMKL_ON_HOLD)
    private val onHoldButWatchedHere = title("tt3", CalendarOrigin.SIMKL_ON_HOLD, CalendarOrigin.PROGRESS)
    private val planned = title("tt4", CalendarOrigin.SIMKL_PLAN_TO_WATCH)
    private val traktWatchlist = title("tt5", CalendarOrigin.TRAKT_WATCHLIST)
    private val wetrakrPlanning = title("tt6", CalendarOrigin.WETRAKR_PLANNING)
    private val plannedButStarted = title("tt7", CalendarOrigin.MDBLIST_WATCHLIST, CalendarOrigin.MDBLIST_WATCHED)
    private val film = title("tt8", CalendarOrigin.SIMKL_PLAN_TO_WATCH, type = CalendarTitleType.MOVIE)
    private val fromUpcomingRow = title("tt9")

    @Test fun everythingOn_keepsTheSameList() {
        val titles = listOf(watching, onHold, planned, film)
        assertSame(titles, calendarTitlesShownInComingUp(titles, emptySet(), ComingUpFilter()))
    }

    @Test fun onHoldOff_leavesOutSimklOnHold_evenWhenWatchedElsewhere() {
        val filter = ComingUpFilter(onHoldShows = false)
        assertFalse(filter.keeps(onHold))
        assertFalse(filter.keeps(onHoldButWatchedHere))
        assertTrue(filter.keeps(watching))
        assertTrue(filter.keeps(planned))
        assertTrue(filter.keeps(film))
    }

    @Test fun notStartedOff_leavesOutSavedShowsFromEveryTracker() {
        val filter = ComingUpFilter(notStartedShows = false)
        assertFalse(filter.keeps(planned))
        assertFalse(filter.keeps(traktWatchlist))
        assertFalse(filter.keeps(wetrakrPlanning))
        assertTrue("watched on MDBList", filter.keeps(plannedButStarted))
        assertTrue(filter.keeps(watching))
        assertTrue("films have their own switch", filter.keeps(film))
    }

    @Test fun filmsOff_leavesOutFilmsOnly() {
        val filter = ComingUpFilter(films = false)
        assertFalse(filter.keeps(film))
        assertTrue(filter.keeps(planned))
        assertTrue(filter.keeps(onHold))
    }

    @Test fun bellOn_alwaysStays() {
        val filter = ComingUpFilter(onHoldShows = false, notStartedShows = false, films = false)
        assertTrue(filter.keeps(title("tt10", CalendarOrigin.SIMKL_ON_HOLD, CalendarOrigin.BELL)))
        assertTrue(filter.keeps(title("tt11", CalendarOrigin.BELL, type = CalendarTitleType.MOVIE)))
    }

    @Test fun upcomingRowShows_stayAsTheyAreInContinueWatching() {
        assertTrue(ComingUpFilter(notStartedShows = false).keeps(fromUpcomingRow))
    }

    @Test fun simklRequest_watchingAndPlannedFilmsOnly() {
        val filter = ComingUpFilter(onHoldShows = false, notStartedShows = false, films = true)
        val shown = calendarTitlesShownInComingUp(listOf(watching, onHold, planned, film), emptySet(), filter)
        assertEquals(listOf(watching, film), shown)
    }

    @Test fun hiddenShowsStillLeave() {
        val filter = ComingUpFilter(films = false)
        assertEquals(listOf(planned), calendarTitlesShownInComingUp(listOf(watching, planned, film), setOf(watching.key), filter))
    }
}
