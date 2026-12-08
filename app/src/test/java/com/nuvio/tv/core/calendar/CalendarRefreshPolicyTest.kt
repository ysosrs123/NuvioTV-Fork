package com.nuvio.tv.core.calendar

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarRefreshPolicyTest {
    private val now = Instant.parse("2026-10-05T23:00:00Z")

    private fun record(
        nextIn: Duration?,
        status: CalendarShowStatus = CalendarShowStatus.RUNNING,
        failures: Int = 0,
        pastIn: Duration? = Duration.ofDays(-2)
    ) = CalendarTitleRecord(
        key = "series:imdb:tt1", type = CalendarTitleType.SERIES, ids = CalendarIds(imdb = "tt1"),
        status = status, failures = failures,
        sources = mapOf(
            CalendarSource.TVMAZE to listOfNotNull(
                pastIn?.let { CalendarEntry(season = 1, episode = 1, airInstantMs = now.plus(it).toEpochMilli()) },
                nextIn?.let { CalendarEntry(season = 1, episode = 2, airInstantMs = now.plus(it).toEpochMilli()) }
            )
        )
    )

    private fun wait(record: CalendarTitleRecord) = Duration.between(now, nextRefreshAt(record, now))

    @Test fun nextReleaseWithinAWeekEverySixHours() {
        assertEquals(Duration.ofHours(6), wait(record(Duration.ofDays(6))))
        assertEquals(Duration.ofHours(6), wait(record(Duration.ofHours(1))))
    }

    @Test fun nextReleaseWithinAMonthDaily() {
        assertEquals(Duration.ofHours(24), wait(record(Duration.ofDays(7))))
        assertEquals(Duration.ofHours(24), wait(record(Duration.ofDays(29))))
    }

    @Test fun laterOrUnknownWeeklyWhileRunning() {
        assertEquals(Duration.ofDays(7), wait(record(Duration.ofDays(45))))
        assertEquals(Duration.ofDays(7), wait(record(null, pastIn = null)))
        assertEquals(Duration.ofDays(7), wait(record(null, CalendarShowStatus.UNKNOWN, pastIn = null)))
        assertEquals(Duration.ofDays(7), wait(record(null, pastIn = Duration.ofDays(-16))))
    }

    @Test fun noDateForTheNextEpisodeDailyWhileOneMayBeNear() {
        assertEquals(Duration.ofHours(24), wait(record(null)))
        assertEquals(Duration.ofHours(24), wait(record(null, CalendarShowStatus.UNKNOWN, pastIn = Duration.ofDays(-14))))
        assertEquals(Duration.ofHours(24), wait(record(null, CalendarShowStatus.IN_PRODUCTION, pastIn = null)))
        assertEquals(Duration.ofDays(7), wait(record(Duration.ofDays(45), CalendarShowStatus.IN_PRODUCTION, pastIn = null)))
        val film = CalendarTitleRecord(
            key = "movie:imdb:tt2", type = CalendarTitleType.MOVIE, ids = CalendarIds(imdb = "tt2"),
            status = CalendarShowStatus.IN_PRODUCTION
        )
        assertEquals(Duration.ofDays(7), wait(film))
    }

    @Test fun aShowNotYetBegunIsAskedDailyForItsFirst90DaysThenWeekly() {
        val waiting = record(null, CalendarShowStatus.IN_PRODUCTION, pastIn = null)
        assertEquals(Duration.ofHours(24), wait(waiting.copy(inProductionSinceMs = now.minus(Duration.ofDays(89)).toEpochMilli())))
        assertEquals(Duration.ofDays(7), wait(waiting.copy(inProductionSinceMs = now.minus(Duration.ofDays(90)).toEpochMilli())))
        assertEquals(Duration.ofDays(7), wait(waiting.copy(inProductionSinceMs = now.minus(Duration.ofDays(900)).toEpochMilli())))
    }

    @Test fun theNotYetBegunDateIsSetOnceAndClearedWhenTheShowBegins() {
        val waiting = record(null, CalendarShowStatus.IN_PRODUCTION, pastIn = null)
        val first = waiting.withInProductionSince(now)
        assertEquals(now.toEpochMilli(), first.inProductionSinceMs)
        assertEquals(now.toEpochMilli(), first.withInProductionSince(now.plus(Duration.ofDays(5))).inProductionSinceMs)
        assertEquals(null, first.copy(status = CalendarShowStatus.RUNNING).withInProductionSince(now).inProductionSinceMs)
    }

    @Test fun aNotYetBegunDateFromAnUnsetClockIsNotTrusted() {
        val waiting = record(null, CalendarShowStatus.IN_PRODUCTION, pastIn = null)
        val fromUnsetClock = waiting.copy(inProductionSinceMs = Instant.parse("1970-01-02T00:00:00Z").toEpochMilli())
        val ahead = waiting.copy(inProductionSinceMs = now.plus(Duration.ofDays(400)).toEpochMilli())
        assertEquals(Duration.ofHours(24), wait(fromUnsetClock))
        assertEquals(Duration.ofHours(24), wait(ahead))
        assertEquals(now.toEpochMilli(), fromUnsetClock.withInProductionSince(now).inProductionSinceMs)
        assertEquals(now.toEpochMilli(), ahead.withInProductionSince(now).inProductionSinceMs)
        assertEquals(null, waiting.withInProductionSince(Instant.parse("1970-01-02T00:00:00Z")).inProductionSinceMs)
    }

    @Test fun endedOrCancelledMonthly() {
        assertEquals(Duration.ofDays(30), wait(record(null, CalendarShowStatus.ENDED)))
        assertEquals(Duration.ofDays(30), wait(record(null, CalendarShowStatus.CANCELLED)))
        assertEquals(Duration.ofHours(6), wait(record(Duration.ofDays(2), CalendarShowStatus.ENDED)))
    }

    @Test fun aPlainDateCountsFromUtcMidnight() {
        val dated = CalendarTitleRecord(
            key = "k", type = CalendarTitleType.SERIES, ids = CalendarIds(imdb = "tt1"),
            sources = mapOf(CalendarSource.TMDB to listOf(CalendarEntry(season = 1, episode = 1, airDate = "2026-10-11")))
        )
        assertEquals(Duration.ofHours(6), wait(dated))
    }

    @Test fun failuresBackOffOneSixAndTwentyFourHours() {
        assertEquals(Duration.ofHours(1), wait(record(Duration.ofDays(1), failures = 1)))
        assertEquals(Duration.ofHours(6), wait(record(Duration.ofDays(1), failures = 2)))
        assertEquals(Duration.ofHours(24), wait(record(Duration.ofDays(1), failures = 3)))
        assertEquals(Duration.ofHours(24), wait(record(Duration.ofDays(1), failures = 9)))
    }

    @Test fun dueWhenTheRefreshTimeHasCome() {
        assertTrue(record(null).copy(nextRefreshAtMs = 0L).isDue(now))
        assertTrue(record(null).copy(nextRefreshAtMs = now.toEpochMilli()).isDue(now))
        assertFalse(record(null).copy(nextRefreshAtMs = now.toEpochMilli() + 1).isDue(now))
    }

    private fun betweenSeasons(tvmazeId: Int? = 83, waitDays: Long = 6, fetchedDaysAgo: Long = 1) =
        record(null, pastIn = Duration.ofDays(-40)).copy(
            tvmazeId = tvmazeId,
            fetchedAtMs = now.minus(Duration.ofDays(fetchedDaysAgo)).toEpochMilli(),
            nextRefreshAtMs = now.plus(Duration.ofDays(waitDays)).toEpochMilli()
        )

    private fun hoursAgo(hours: Long) = now.minus(Duration.ofHours(hours)).toEpochMilli()

    @Test fun theChangedShowsListIsReadAboutOnceADay() {
        val shows = listOf(betweenSeasons())
        assertEquals(CalendarTvMazeUpdatesPeriod.WEEK, calendarTvMazeUpdatesPeriod(shows, 0L, now))
        assertEquals(null, calendarTvMazeUpdatesPeriod(shows, hoursAgo(19), now))
        assertEquals(CalendarTvMazeUpdatesPeriod.DAY, calendarTvMazeUpdatesPeriod(shows, hoursAgo(20), now))
        assertEquals(CalendarTvMazeUpdatesPeriod.DAY, calendarTvMazeUpdatesPeriod(shows, hoursAgo(23), now))
        assertEquals(CalendarTvMazeUpdatesPeriod.WEEK, calendarTvMazeUpdatesPeriod(shows, hoursAgo(30), now))
        assertEquals(CalendarTvMazeUpdatesPeriod.WEEK, calendarTvMazeUpdatesPeriod(shows, now.plus(Duration.ofDays(3)).toEpochMilli(), now))
    }

    @Test fun theDayListCoversAGapUpTo23HoursAndNoMore() {
        val shows = listOf(betweenSeasons())
        val at23 = now.minus(Duration.ofHours(23)).toEpochMilli()
        assertEquals(CalendarTvMazeUpdatesPeriod.DAY, calendarTvMazeUpdatesPeriod(shows, at23, now))
        assertEquals(CalendarTvMazeUpdatesPeriod.WEEK, calendarTvMazeUpdatesPeriod(shows, at23 - 1, now))
        assertEquals(CalendarTvMazeUpdatesPeriod.WEEK, calendarTvMazeUpdatesPeriod(shows, hoursAgo(24), now))
    }

    @Test fun aFailedReadWaitsSixHoursBeforeTheNextTry() {
        val shows = listOf(betweenSeasons())
        assertEquals(null, calendarTvMazeUpdatesPeriod(shows, 0L, now, lastFailedAtMs = hoursAgo(5)))
        assertEquals(null, calendarTvMazeUpdatesPeriod(shows, 0L, now, lastFailedAtMs = hoursAgo(6) + 1))
        assertEquals(CalendarTvMazeUpdatesPeriod.WEEK, calendarTvMazeUpdatesPeriod(shows, 0L, now, lastFailedAtMs = hoursAgo(6)))
        assertEquals(CalendarTvMazeUpdatesPeriod.DAY, calendarTvMazeUpdatesPeriod(shows, hoursAgo(22), now, lastFailedAtMs = hoursAgo(7)))
        val clockWentBack = now.plus(Duration.ofHours(2)).toEpochMilli()
        assertEquals(CalendarTvMazeUpdatesPeriod.WEEK, calendarTvMazeUpdatesPeriod(shows, 0L, now, lastFailedAtMs = clockWentBack))
    }

    @Test fun theListIsNotReadWhenNoShowWaitsLongerThanADay() {
        assertEquals(null, calendarTvMazeUpdatesPeriod(emptyList(), 0L, now))
        assertEquals(null, calendarTvMazeUpdatesPeriod(listOf(betweenSeasons(waitDays = 1)), 0L, now))
        assertEquals(null, calendarTvMazeUpdatesPeriod(listOf(betweenSeasons(tvmazeId = null)), 0L, now))
        assertEquals(null, calendarTvMazeUpdatesPeriod(listOf(betweenSeasons().copy(failures = 1)), 0L, now))
        val film = betweenSeasons().copy(type = CalendarTitleType.MOVIE)
        assertEquals(null, calendarTvMazeUpdatesPeriod(listOf(film), 0L, now))
    }

    @Test fun aShowChangedOnTvMazeSinceItsLastFetchIsAskedNow() {
        val show = betweenSeasons()
        val changed = listOf(show).dueFromTvMazeUpdates(mapOf(83 to hoursAgo(2)), now).single()
        assertEquals(0L, changed.nextRefreshAtMs)
        assertTrue(changed.isDue(now))
    }

    @Test fun aShowNotChangedSinceItsLastFetchKeepsItsTurn() {
        val show = betweenSeasons(fetchedDaysAgo = 1)
        assertEquals(show, listOf(show).dueFromTvMazeUpdates(mapOf(83 to hoursAgo(30)), now).single())
        assertEquals(show, listOf(show).dueFromTvMazeUpdates(mapOf(1 to hoursAgo(2)), now).single())
        assertEquals(show, listOf(show).dueFromTvMazeUpdates(emptyMap(), now).single())
        val failing = show.copy(failures = 2)
        assertEquals(failing, listOf(failing).dueFromTvMazeUpdates(mapOf(83 to hoursAgo(2)), now).single())
    }

    @Test fun anEndedShowChangedOnTvMazeIsAskedNowToo() {
        val ended = betweenSeasons().copy(status = CalendarShowStatus.ENDED)
        assertEquals(0L, listOf(ended).dueFromTvMazeUpdates(mapOf(83 to hoursAgo(2)), now).single().nextRefreshAtMs)
    }
}
