package com.nuvio.tv.core.calendar

import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.runBlocking
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarHeadStartTest {
    private val now = Instant.parse("2026-10-06T05:00:00Z")

    private fun record(
        n: Int, imdb: String? = "tt$n", tvdb: Long? = null, type: CalendarTitleType = CalendarTitleType.SERIES,
        fetchedAtMs: Long = 0L, sources: Map<CalendarSource, List<CalendarEntry>> = emptyMap(),
        origins: Set<CalendarOrigin> = setOf(CalendarOrigin.LIBRARY)
    ) = CalendarTitleRecord(
        key = "series:$n", type = type, ids = CalendarIds(imdb = imdb, tmdb = n.toLong(), tvdb = tvdb), name = "Show $n",
        origins = origins, fetchedAtMs = fetchedAtMs, sources = sources
    )

    private fun wanted(records: List<CalendarTitleRecord>, lastAtMs: Long = 0L, failedAtMs: Long = 0L) =
        calendarHeadStartWanted(records, lastAtMs, now, failedAtMs)

    private val dated = mapOf(CalendarSource.TRAKT to listOf(CalendarEntry(season = 1, episode = 2, airDate = "2026-10-09")))

    @Test fun onlyManyShowsWithoutAnyDateAreWorthTheFile() {
        assertEquals(20, wanted((1..20).map { record(it) }).size)
        assertTrue(wanted((1..19).map { record(it) }).isEmpty())
        val others = listOf(
            record(20, fetchedAtMs = 1L), record(21, sources = dated), record(22, imdb = null),
            record(23, type = CalendarTitleType.MOVIE)
        )
        assertTrue(wanted((1..19).map { record(it) } + others).isEmpty())
    }

    @Test fun theFileIsReadOnceADayAndAFailedReadWaitsAnHour() {
        val records = (1..20).map { record(it) }
        assertTrue(wanted(records, lastAtMs = now.minus(Duration.ofHours(23)).toEpochMilli()).isEmpty())
        assertFalse(wanted(records, lastAtMs = now.minus(Duration.ofHours(25)).toEpochMilli()).isEmpty())
        assertFalse(wanted(records, lastAtMs = now.plus(Duration.ofDays(9)).toEpochMilli()).isEmpty())
        assertTrue(wanted(records, failedAtMs = now.minus(Duration.ofMinutes(59)).toEpochMilli()).isEmpty())
        assertFalse(wanted(records, failedAtMs = now.minus(Duration.ofMinutes(61)).toEpochMilli()).isEmpty())
    }

    private fun read(json: String, vararg wanted: String, keepReading: () -> Boolean = { true }) =
        runBlocking { readTvMazeSchedule(Buffer().writeUtf8(json), wanted.toSet(), keepReading) }

    @Test fun aShowTakesItsDatesAndEverythingTheDateRulesNeed() {
        val shows = read("[$STREAMED_1,$OTHER,$STREAMED_2,$ANIME]", "imdb:tt1", "tvdb:300")
        assertEquals(listOf(11, 33), shows.map { it.id })
        val records = listOf(record(1), record(2), record(3, imdb = null, tvdb = 300L)).withHeadStart(shows, now)

        val streamed = records[0]
        assertEquals(listOf("S2E1", "S2E2"), streamed.entries.map { it.slot })
        assertEquals("2026-10-09", streamed.entries[0].airDate)
        assertEquals(Instant.parse("2026-10-16T07:00:00Z").toEpochMilli(), streamed.entries[1].airInstantMs)
        assertTrue(streamed.tvmazeStreaming)
        assertFalse(streamed.tvmazeAnime)
        assertEquals(11, streamed.tvmazeId)
        assertEquals("Stream+", streamed.network)
        assertEquals("https://static.example/1.jpg", streamed.poster)
        assertEquals(CalendarShowStatus.RUNNING, streamed.status)
        assertEquals(100L, streamed.ids.tvdb)

        val anime = records[2]
        assertTrue(anime.tvmazeAnime)
        assertFalse(anime.tvmazeStreaming)
        assertEquals("Asia/Tokyo", anime.networkZone)
    }

    @Test fun aHeadStartIsNotAReadSoTheShowStaysDue() {
        val given = listOf(record(1)).withHeadStart(read("[$STREAMED_1]", "imdb:tt1"), now).single()
        assertTrue(given.isDue(now))
        assertEquals(0L, given.fetchedAtMs)
        assertNull(given.sourceFetchedAtMs[CalendarSource.TVMAZE])
    }

    @Test fun aShowTheFileLeavesOutOrThatHasDatesIsNotTouched() {
        val shows = read("[$STREAMED_1]", "imdb:tt1")
        val missing = record(2)
        val withDates = record(1, sources = dated)
        val readBefore = record(1, fetchedAtMs = 5L)
        val result = listOf(missing, withDates, readBefore).withHeadStart(shows, now)
        assertSame(missing, result[0])
        assertSame(withDates, result[1])
        assertSame(readBefore, result[2])
        assertEquals(listOf(missing), listOf(missing).withHeadStart(read("[]", "imdb:tt2"), now))
    }

    @Test fun theReadStopsWhenAskedTo() {
        assertThrows(CalendarFetchException::class.java) { read("[$STREAMED_1]", "imdb:tt1", keepReading = { false }) }
    }

    @Test fun bellsComeFirstThenShowsWithAHeadStart() {
        val given = listOf(record(3)).withHeadStart(
            listOf(CalendarScheduledShow(3, CalendarShowDates(ids = CalendarIds(imdb = "tt3"), entries = dated.values.first()))), now
        ).single()
        val bell = record(4, origins = setOf(CalendarOrigin.BELL))
        val notDue = record(5).copy(nextRefreshAtMs = now.plusSeconds(60).toEpochMilli())
        val order = listOf(record(1), record(2), given, bell, notDue).inRefreshOrder(now)
        assertEquals(listOf(4L, 3L, 1L, 2L), order.map { it.ids.tmdb })
    }

    private companion object {
        const val STREAM_SHOW = """{"id":11,"name":"Streamed","type":"Scripted","language":"English","status":"Running","network":null,
            "webChannel":{"id":1,"name":"Stream+","country":null},"externals":{"tvrage":null,"thetvdb":100,"imdb":"tt1"},
            "image":{"medium":"http://static.example/1.jpg","original":null},"rating":{"average":7.1},"_links":{"self":{"href":"x"}}}"""
        const val STREAMED_1 = """{"id":1,"name":"One","season":2,"number":1,"type":"regular","airdate":"2026-10-09","airtime":"",
            "airstamp":"2026-10-09T12:00:00+00:00","runtime":null,"_embedded":{"show":$STREAM_SHOW}}"""
        const val STREAMED_2 = """{"id":2,"name":"Two","season":2,"number":2,"type":"regular","airdate":"2026-10-16","airtime":"03:00",
            "airstamp":"2026-10-16T07:00:00+00:00","_embedded":{"show":$STREAM_SHOW}}"""
        const val OTHER = """{"id":3,"season":1,"number":1,"airdate":"2026-10-09","_embedded":{"show":{"id":22,"externals":{"imdb":"tt22"}}}}"""
        const val ANIME = """{"id":4,"season":1,"number":3,"airdate":"2026-10-10","airtime":"23:00","airstamp":"2026-10-10T14:00:00+00:00",
            "_embedded":{"show":{"id":33,"name":"Anime","type":"Animation","language":"Japanese","status":"Running",
            "network":{"name":"TV","country":{"timezone":"Asia/Tokyo"}},"externals":{"imdb":null,"thetvdb":300}}}}"""
    }
}
