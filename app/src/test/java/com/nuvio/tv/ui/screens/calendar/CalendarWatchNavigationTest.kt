package com.nuvio.tv.ui.screens.calendar

import com.nuvio.tv.core.calendar.CalendarWatchTarget
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarWatchNavigationTest {

    private val target = CalendarWatchTarget(
        contentId = "tt0944947",
        contentType = "series",
        name = "Show",
        poster = null,
        backdrop = null,
        logo = null,
        videoId = null,
        season = 2,
        episode = 10,
        episodeTitle = "Finale"
    )

    @Test
    fun `the show's page focuses the calendar episode without moving on to the next season`() {
        val route = calendarDetailRoute(target)

        assertTrue(route, route.contains("returnFocusSeason=2"))
        assertTrue(route, route.contains("returnFocusEpisode=10"))
        assertTrue(route, route.contains("returnFocusAllowSeasonAdvance=false"))
    }
}
