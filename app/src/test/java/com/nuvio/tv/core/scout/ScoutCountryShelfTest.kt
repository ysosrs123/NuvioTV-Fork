package com.nuvio.tv.core.scout

import com.nuvio.tv.core.ratinglimit.RatingLimit
import com.nuvio.tv.core.ratinglimit.RatingLimitGate
import com.nuvio.tv.domain.model.ScoutExclusions
import com.nuvio.tv.domain.model.ScoutPick
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

class ScoutCountryShelfTest {
    private val today = LocalDate.of(2026, 12, 6)

    private fun candidate(id: Int, popularity: Double, tv: Boolean = false, opened: String? = null) =
        ScoutCountryCandidate(ScoutPick(tmdbId = id, tv = tv, name = "Title $id", poster = "p$id"), popularity, opened)

    private fun list(count: Int, tv: Boolean = false) = (1..count).map { candidate(it, (100 - it).toDouble(), tv) }

    private fun keys(vararg ids: Int) = ScoutExclusions(tmdbKeys = ids.map { "movie:$it" }.toSet())

    @Test
    fun `the Top 10 asks for subscription titles in the country from the last two years`() {
        val query = scoutCountryQuery(ScoutCountryRow.TOP, "es", today, family = false)
        assertEquals("flatrate", query.monetization)
        assertEquals("ES", query.movie!!.watchRegion)
        assertEquals("ES", query.tv!!.watchRegion)
        assertEquals("2024-12-06", query.movie!!.releaseDateGte)
        assertEquals("2026-12-06", query.movie!!.releaseDateLte)
        assertEquals("2024-12-06", query.tv!!.releaseDateGte)
        assertTrue(query.tv!!.withoutGenres!!.split(',').containsAll(listOf("10763", "10764", "10766", "10767")))
        assertNull(query.movie!!.certificationCountry)
    }

    @Test
    fun `in cinemas asks for theatrical openings in the country over the last six weeks, films only`() {
        val query = scoutCountryQuery(ScoutCountryRow.CINEMA, "AU", today, family = false)
        assertNull(query.tv)
        assertEquals("AU", query.region)
        assertEquals("2|3", query.releaseType)
        assertEquals("2026-10-25", query.openedFrom)
        assertEquals("2026-12-06", query.openedTo)
        assertNull(query.monetization)
    }

    @Test
    fun `made in uses the From country tune's own limits`() {
        val query = scoutCountryQuery(ScoutCountryRow.MADE, "ES", today, family = false)
        val tune = ScoutAnswers(tunes = setOf(ScoutTune.FROM_COUNTRY)).slice(today, "ES")
        assertEquals(tune.movie, query.movie)
        assertEquals(tune.tv, query.tv)
        assertEquals("ES", query.movie!!.withOriginCountry)
        assertEquals("es", query.movie!!.withOriginalLanguage)
        assertEquals(20, query.movie!!.voteCountGte)
        assertEquals(5, query.tv!!.voteCountGte)
        assertEquals(6.0, query.movie!!.voteAverageGte!!, 0.0)
    }

    @Test
    fun `Family night and kids profiles ask every row for family ratings and no horror`() {
        ScoutCountryRow.entries.forEach { row ->
            val query = scoutCountryQuery(row, "AU", today, family = true)
            listOfNotNull(query.movie, query.tv).forEach { f ->
                assertEquals(row.name, "AU", f.certificationCountry)
                assertTrue(row.name, f.withoutGenres!!.split(',').contains("27"))
            }
        }
        assertEquals("PG", scoutCountryQuery(ScoutCountryRow.TOP, "AU", today, family = true).movie!!.certificationLte)
    }

    @Test
    fun `films and series are merged into one list by popularity, each title once`() {
        val movies = listOf(candidate(1, 50.0), candidate(2, 10.0))
        val series = listOf(candidate(3, 70.0, tv = true), candidate(4, 30.0, tv = true), candidate(1, 99.0))
        assertEquals(listOf("tv:3", "movie:1", "tv:4", "movie:2"), scoutCountryMerge(movies, series).map { it.pick.key })
    }

    @Test
    fun `the Top 10 keeps watched titles and marks them, other rows leave them out`() {
        val candidates = list(12)
        val watched = keys(2)
        val top = scoutCountryShown(ScoutCountryRow.TOP, scoutCountryCandidates(ScoutCountryRow.TOP, candidates, ScoutExclusions(), watched), watched)
        assertEquals(10, top.size)
        assertEquals((1..10).toList(), top.map { it.rank })
        assertTrue(top[1].watched)
        assertFalse(top[0].watched)
        val made = scoutCountryCandidates(ScoutCountryRow.MADE, candidates, ScoutExclusions(), watched)
        assertFalse(made.any { it.pick.tmdbId == 2 })
    }

    @Test
    fun `the Top 10 still leaves out what the profile said never to show, and the ranks close up`() {
        val allowed = scoutCountryCandidates(ScoutCountryRow.TOP, list(12), keys(1), ScoutExclusions())
        val top = scoutCountryShown(ScoutCountryRow.TOP, allowed, ScoutExclusions())
        assertEquals(2, top.first().pick.tmdbId)
        assertEquals(1, top.first().rank)
    }

    private fun seen(id: String, type: String, title: String) = com.nuvio.tv.domain.model.WatchedItem(
        contentId = id, contentType = type, title = title, releaseInfo = null, watchedAt = 1L
    )

    @Test
    fun `with watched titles hidden the Top 10 leaves them out and the rest keep their numbers`() {
        val finished = scoutFinished(emptyList(), setOf("tmdb:2", "tt5"), emptySet()) { imdb, _ -> 5.takeIf { imdb == "tt5" } }
        val top = scoutCountryShown(ScoutCountryRow.TOP, list(12), keys(2, 5), finished)
        assertEquals(listOf(1, 3, 4, 6, 7, 8, 9, 10), top.map { it.rank })
        assertFalse(top.any { it.watched })
    }

    @Test
    fun `a show only started stays in the Top 10 with its mark, a finished one goes`() {
        val shows = (1..10).map { candidate(it, (100 - it).toDouble(), tv = true) }
        val watched = ScoutExclusions(tmdbKeys = setOf("tv:1", "tv:2"))
        val finished = scoutFinished(emptyList(), emptySet(), setOf("tmdb:2")) { _, _ -> null }
        val top = scoutCountryShown(ScoutCountryRow.TOP, shows, watched, finished)
        assertEquals(9, top.size)
        assertTrue(top.first { it.pick.tmdbId == 1 }.watched)
        assertFalse(top.any { it.pick.tmdbId == 2 })
    }

    @Test
    fun `a film and a show with the same number or name are not mixed up`() {
        val history = listOf(seen("tt9", "movie", "Fargo"), seen("tt8", "series", "Fargo"))
        val finished = scoutFinished(history, setOf("tt9", "tmdb:7"), emptySet()) { _, _ -> null }
        val film = candidate(1, 1.0).pick.copy(name = "Fargo", released = null)
        assertTrue(finished.has(film))
        assertFalse(finished.has(film.copy(tv = true)))
        assertTrue(finished.has(candidate(7, 1.0).pick))
        assertFalse(finished.has(candidate(7, 1.0, tv = true).pick))
    }

    @Test
    fun `a Top 10 watched to the last title is not shown`() {
        val finished = scoutFinished(emptyList(), (1..10).map { "tmdb:$it" }.toSet(), emptySet()) { _, _ -> null }
        assertTrue(scoutCountryShown(ScoutCountryRow.TOP, list(10), ScoutExclusions(), finished).isEmpty())
    }

    @Test
    fun `a row with fewer than ten titles is hidden`() {
        ScoutCountryRow.entries.forEach { row ->
            assertTrue(row.name, scoutCountryShown(row, list(9), ScoutExclusions()).isEmpty())
            assertEquals(row.name, 10, scoutCountryShown(row, list(10), ScoutExclusions()).size)
        }
    }

    @Test
    fun `cinema and made in rows hold up to twenty titles with no numbers, cinema keeps its dates`() {
        val films = (1..25).map { candidate(it, (100 - it).toDouble(), opened = "2026-11-2$it".take(10)) }
        val shown = scoutCountryShown(ScoutCountryRow.CINEMA, films, ScoutExclusions())
        assertEquals(SCOUT_COUNTRY_ROW_MOST, shown.size)
        assertTrue(shown.all { it.rank == null && !it.watched })
        assertEquals(films.first().opened, shown.first().opened)
    }

    @Test
    fun `the opening day is the earliest theatrical date, digital releases do not count`() {
        val dates = listOf(4 to "2026-10-01T00:00:00.000Z", 3 to "2026-11-20T00:00:00.000Z", 2 to "2026-11-14T00:00:00.000Z", null to "2026-01-01")
        assertEquals("2026-11-14", scoutCountryOpened(dates))
        assertNull(scoutCountryOpened(listOf(4 to "2026-10-01", 5 to "2026-10-02")))
    }

    @Test
    fun `a kids profile's rating limit applies to every row before the threshold`() = runBlocking {
        val gate = mockk<RatingLimitGate>()
        coEvery { gate.keepFitting(any(), any<List<Any>>(), any(), any()) } answers {
            val idOf = arg<(Any) -> Pair<String, String>>(3)
            secondArg<List<Any>>().filter { idOf(it).first.removePrefix("tmdb:").toInt() % 2 == 0 }
        }
        val limit = ScoutLimit(gate, RatingLimit.PG)
        ScoutCountryRow.entries.forEach { row ->
            val shown = scoutCountryRowFor(row, list(30), ScoutExclusions(), ScoutExclusions(), ScoutExclusions(), limit)
            assertTrue(row.name, shown.isNotEmpty())
            assertTrue(row.name, shown.all { it.pick.tmdbId % 2 == 0 })
            assertTrue(row.name, scoutCountryRowFor(row, list(18), ScoutExclusions(), ScoutExclusions(), ScoutExclusions(), limit).isEmpty())
        }
        val top = scoutCountryRowFor(ScoutCountryRow.TOP, list(30), ScoutExclusions(), ScoutExclusions(), ScoutExclusions(), limit)
        assertEquals(listOf(2, 4, 6, 8, 10, 12, 14, 16, 18, 20), top.map { it.pick.tmdbId })
        assertEquals((1..10).toList(), top.map { it.rank })
    }

    @Test
    fun `without a limit a row is only Scout's leave-outs and its own rules`() = runBlocking {
        val shown = scoutCountryRowFor(ScoutCountryRow.CINEMA, list(12), ScoutExclusions(), keys(1, 2), ScoutExclusions(), null)
        assertEquals(10, shown.size)
        assertEquals(3, shown.first().pick.tmdbId)
        assertTrue(scoutCountryRowFor(ScoutCountryRow.CINEMA, list(12), ScoutExclusions(), keys(1, 2, 3), ScoutExclusions(), null).isEmpty())
    }

    @Test
    fun `rows are kept for a day per country, language and Family night`() {
        assertEquals("ES|es-ES|x", scoutCountryKey("es", "es-ES", false))
        assertEquals("ES|es-ES|f", scoutCountryKey("ES", "es-ES", true))
        assertTrue(scoutCountryKey("ES", "en-US", false) != scoutCountryKey("ES", "es-ES", false))
        val now = 10L * SCOUT_COUNTRY_KEPT_MS
        assertTrue(scoutCountryKeptFresh(now - 1000, now))
        assertFalse(scoutCountryKeptFresh(now - SCOUT_COUNTRY_KEPT_MS, now))
        assertFalse(scoutCountryKeptFresh(now + 1000, now))
    }

    @Test
    fun `the kept file holds rows one by one for the newest few keys, old rows included`() {
        val now = 10L * SCOUT_COUNTRY_KEPT_MS
        var kept = emptyMap<String, ScoutCountryKept>()
        kept = kept.withKeptRow("OLD", ScoutCountryRow.TOP, ScoutCountryKeptRow(now - 3 * SCOUT_COUNTRY_KEPT_MS, list(10)))
        (1..3).forEach { kept = kept.withKeptRow("K$it", ScoutCountryRow.TOP, ScoutCountryKeptRow(now - it * 1000L, list(10))) }
        assertEquals(4, kept.size)
        assertTrue("OLD" in kept)
        kept = kept.withKeptRow("K1", ScoutCountryRow.CINEMA, ScoutCountryKeptRow(now, list(12)))
        assertEquals(setOf("top", "cinema"), kept.getValue("K1").rows.keys)
        kept = kept.withKeptRow("NEW", ScoutCountryRow.MADE, ScoutCountryKeptRow(now, list(10)))
        assertEquals(4, kept.size)
        assertFalse("OLD" in kept)
    }

    @Test
    fun `a row kept today is used, a failed row waits fifteen minutes before TMDB is asked again`() {
        val now = 10L * SCOUT_COUNTRY_KEPT_MS
        assertEquals(ScoutCountryFetch.KEPT, scoutCountryFetch(now - 1000, null, now))
        assertEquals(ScoutCountryFetch.KEPT, scoutCountryFetch(now - 1000, now - 1000, now))
        assertEquals(ScoutCountryFetch.ASK, scoutCountryFetch(null, null, now))
        assertEquals(ScoutCountryFetch.ASK, scoutCountryFetch(now - SCOUT_COUNTRY_KEPT_MS, null, now))
        assertEquals(ScoutCountryFetch.WAIT, scoutCountryFetch(now - SCOUT_COUNTRY_KEPT_MS, now - 60_000, now))
        assertEquals(ScoutCountryFetch.WAIT, scoutCountryFetch(null, now - 60_000, now))
        assertEquals(ScoutCountryFetch.ASK, scoutCountryFetch(null, now - SCOUT_COUNTRY_RETRY_MS, now))
    }

    @Test
    fun `when TMDB cannot be reached the last kept copy is used whatever its age`() {
        val old = ScoutCountryKeptRow(0L, list(12))
        assertEquals(list(12) to true, scoutCountryAfterAsk(null, old))
        assertEquals(emptyList<ScoutCountryCandidate>() to true, scoutCountryAfterAsk(null, null))
        assertEquals(list(11) to false, scoutCountryAfterAsk(list(11), old))
    }

    @Test
    fun `a failure that leaves nothing keeps the rows on screen, an honest empty result clears them`() {
        val title = ScoutCountryTitle(candidate(1, 1.0).pick, rank = 1)
        val shown = mapOf(ScoutCountryRow.TOP to listOf(title))
        assertEquals(shown, scoutCountryNextRows(shown, "ES", ScoutCountryShelfResult(emptyMap(), failed = true), "ES"))
        assertEquals(shown, scoutCountryNextRows(shown, "ES", null, "ES"))
        assertTrue(scoutCountryNextRows(shown, "ES", ScoutCountryShelfResult(emptyMap(), failed = false), "ES").isEmpty())
        assertTrue(scoutCountryNextRows(shown, "ES", ScoutCountryShelfResult(emptyMap(), failed = true), "PT").isEmpty())
        val next = mapOf(ScoutCountryRow.MADE to listOf(title))
        assertEquals(next, scoutCountryNextRows(shown, "ES", ScoutCountryShelfResult(next, failed = true), "ES"))
    }

    @Test
    fun `the country is the box's region from the system, not Arc's chosen language`() {
        val appLanguage = Locale.forLanguageTag("es-419")
        assertEquals("419", appLanguage.country)
        assertEquals("ES", scoutBoxRegion(Locale.forLanguageTag("es-ES")))
        assertEquals("PT", scoutBoxRegion(Locale.forLanguageTag("pt-PT")))
        assertEquals("AU", scoutBoxRegion(Locale.forLanguageTag("en-AU")))
        assertNull(scoutBoxRegion(appLanguage))
        assertNull(scoutBoxRegion(Locale.forLanguageTag("es")))
        assertNull(scoutBoxRegion(Locale("en", "1A")))
        assertNull(scoutBoxRegion(null))
    }
}
