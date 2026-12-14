package com.nuvio.tv.core.scout.ask

import com.nuvio.tv.domain.model.TmdbCollectionMediaType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

private fun reply(rowName: String) = """{"rowName":"$rowName","includeSeen":false,"titles":[]}"""

private fun saved(id: String) = AskSavedItem(id = id, series = false, name = id)

class AskRecipeTest {
    private val today = LocalDate.of(2026, 12, 12)

    @Test
    fun `the AI's line becomes a draft, whatever the spacing and case`() {
        val draft = parseRecipeDraft(reply("fits=YES; type=movie ;sort=Hidden; all=comedy, crime; any=; out=horror; from=0; to=0; last=10; countries=kr; language=KO; keywords=heist, small town"))!!
        assertTrue(draft.fits)
        assertFalse(draft.series)
        assertEquals(AskRecipeSort.HIDDEN, draft.sort)
        assertEquals(listOf("comedy", "crime"), draft.allGenres)
        assertEquals(listOf("horror"), draft.leaveOutGenres)
        assertNull(draft.fromYear)
        assertEquals(10, draft.lastYears)
        assertEquals(listOf("kr"), draft.countries)
        assertEquals("ko", draft.language)
        assertEquals(listOf("heist", "small town"), draft.keywords)
    }

    @Test
    fun `a line without a type or with an unknown one is no draft`() {
        assertNull(parseRecipeDraft(reply("fits=yes; sort=best")))
        assertNull(parseRecipeDraft(reply("fits=yes; type=podcast")))
        assertNull(parseRecipeDraft("not json at all"))
        assertEquals(AskRecipeSort.POPULAR, parseRecipeDraft(reply("fits=yes; type=series; sort=weird"))!!.sort)
    }

    @Test
    fun `genres become TMDB ids for films and for series, and or are never mixed in one search`() {
        val films = AskRecipeDraft(fits = true, series = false, sort = AskRecipeSort.POPULAR, allGenres = listOf("science fiction"), anyGenres = listOf("comedy", "family", "nonsense"), leaveOutGenres = listOf("horror"))
        val recipe = films.toRecipe(emptyMap(), 2026)!!
        assertEquals("878", recipe.withGenres)
        assertEquals("27", recipe.withoutGenres)
        val series = films.copy(series = true, leaveOutGenres = listOf("animation")).toRecipe(emptyMap(), 2026)!!
        assertEquals("10765", series.withGenres)
        assertEquals("16", series.withoutGenres)
        assertEquals("35|10751", films.copy(allGenres = emptyList()).toRecipe(emptyMap(), 2026)!!.withGenres)
    }

    @Test
    fun `a genre series cannot be searched by makes no recipe, so the AI's own list stays`() {
        val draft = AskRecipeDraft(fits = true, series = true, sort = AskRecipeSort.POPULAR, allGenres = listOf("horror"))
        assertNull(draft.toRecipe(emptyMap(), 2026))
        assertNotNull(draft.copy(series = false).toRecipe(emptyMap(), 2026))
    }

    @Test
    fun `no recipe when the AI says it does not fit or nothing is left to search by`() {
        val base = AskRecipeDraft(fits = true, series = false, sort = AskRecipeSort.BEST, keywords = listOf("heist"))
        assertNotNull(base.toRecipe(mapOf("heist" to 10051), 2026))
        assertNull(base.copy(fits = false).toRecipe(mapOf("heist" to 10051), 2026))
        assertNull(base.toRecipe(emptyMap(), 2026))
        assertNull(base.copy(keywords = emptyList(), countries = listOf("Korea"), language = "korean").toRecipe(emptyMap(), 2026))
        assertNull(base.copy(keywords = emptyList(), anyGenres = listOf("nonsense")).toRecipe(emptyMap(), 2026))
    }

    @Test
    fun `codes and years are checked and only matched keywords are kept`() {
        val draft = AskRecipeDraft(
            fits = true, series = false, sort = AskRecipeSort.POPULAR,
            fromYear = 1700, toYear = 2015, countries = listOf("kr", "jp", "korea"), language = "ja",
            keywords = listOf("heist", "made up", "time travel", "space", "robots")
        )
        val recipe = draft.toRecipe(mapOf("heist" to 1, "time travel" to 2, "space" to 3, "robots" to 4), 2026)!!
        assertNull(recipe.fromYear)
        assertEquals(2015, recipe.toYear)
        assertEquals("KR|JP", recipe.countries)
        assertEquals("ja", recipe.language)
        assertEquals("1|2|3", recipe.keywords)
    }

    @Test
    fun `the last ten years moves with the calendar`() {
        val recipe = AskRecipeDraft(fits = true, series = false, sort = AskRecipeSort.POPULAR, allGenres = listOf("comedy"), fromYear = 2016, lastYears = 10)
            .toRecipe(emptyMap(), 2026)!!
        assertNull(recipe.fromYear)
        assertEquals("2016-01-01", recipe.source("Row", today).filters.releaseDateGte)
        assertEquals("2020-01-01", recipe.source("Row", LocalDate.of(2030, 3, 1)).filters.releaseDateGte)
    }

    @Test
    fun `each sort asks TMDB its own way, with vote floors on best and hidden gems`() {
        fun src(sort: String, series: Boolean = false) = AskRecipe(series = series, sort = sort, withGenres = "35").source("Row", today)
        assertEquals("popularity.desc", src("popular").sortBy)
        assertEquals(TmdbCollectionMediaType.MOVIE, src("popular").mediaType)
        assertEquals("vote_average.desc", src("best").sortBy)
        assertEquals(1000, src("best").filters.voteCountGte)
        assertEquals(300, src("best", series = true).filters.voteCountGte)
        assertEquals(TmdbCollectionMediaType.TV, src("best", series = true).mediaType)
        assertEquals(1500, src("hidden").filters.voteCountLte)
        assertNull(src("best").filters.voteCountLte)
        assertEquals("primary_release_date.desc", src("newest").sortBy)
        assertEquals("first_air_date.desc", src("newest", series = true).sortBy)
        assertEquals("2026-12-12", src("newest").filters.releaseDateLte)
    }

    @Test
    fun `new titles take turns with the AI's picks, no title twice, at most thirty`() {
        val mixed = livingItems(listOf(saved("a"), saved("b"), saved("x")), listOf(saved("x"), saved("y")))
        assertEquals(listOf("a", "x", "b", "y"), mixed.map { it.id })
        assertEquals(30, livingItems(List(40) { saved("n$it") }, List(40) { saved("p$it") }).size)
    }

    @Test
    fun `a new row tries a recipe at once, a recipe row refills daily, a plain row weekly`() {
        val day = 24L * 60 * 60 * 1000
        val plain = AskSavedRow(id = "1", question = "q", name = "n", refreshedAt = 0L, items = emptyList())
        assertTrue(plain.dueForRefresh(1L))
        val noAnswer = plain.copy(attemptedAt = 1L)
        assertFalse(noAnswer.dueForRefresh(day / 4))
        assertTrue(noAnswer.dueForRefresh(day / 4 + 1))
        val tried = plain.copy(recipeTriedAt = 1L)
        assertFalse(tried.dueForRefresh(day))
        assertTrue(tried.dueForRefresh(7 * day))
        val living = tried.copy(recipe = AskRecipe(series = false, sort = "popular", withGenres = "35"))
        assertFalse(living.dueForRefresh(day - 1))
        assertTrue(living.dueForRefresh(day))
        assertFalse(living.copy(attemptedAt = day).dueForRefresh(day + 1))
    }

    @Test
    fun `a refill drops kept titles that have been watched or started since, with or without enough new ones`() {
        val seen = AskSeen(ids = setOf("p1", "n1"))
        val row = AskSavedRow(id = "1", question = "q", name = "n", refreshedAt = 0L, items = listOf(saved("p1"), saved("p2")), picks = listOf(saved("p1"), saved("p2")))
        val full = row.refilled(List(9) { saved("n$it").toMeta() }, seen, 5L)
        assertEquals(5L, full.refreshedAt)
        assertEquals(listOf("p2"), full.picks!!.map { it.id })
        assertFalse(full.items.any { it.id == "p1" || it.id == "n1" })
        assertEquals("n0", full.items.first().id)
        val thin = row.refilled(listOf(saved("n2").toMeta()), seen, 5L)
        assertEquals(listOf("p2"), thin.items.map { it.id })
        assertEquals(listOf("p2"), thin.picks!!.map { it.id })
        val firstRefill = row.copy(picks = null, items = listOf(saved("p1"), saved("p3"))).refilled(List(8) { saved("m$it").toMeta() }, seen, 5L)
        assertEquals(listOf("p3"), firstRefill.picks!!.map { it.id })
    }

    @Test
    fun `the recipe question carries today's date and comes back as a draft`() = runTest {
        val transport = object : AskTransport {
            val bodies = mutableListOf<String?>()
            override suspend fun send(request: AskHttpRequest): AskHttpResponse {
                bodies += request.body
                return AskHttpResponse(200, """{"choices":[{"finish_reason":"stop","message":{"content":"{\"rowName\":\"fits=yes; type=series; sort=best; all=crime\",\"includeSeen\":false,\"titles\":[]}"}}]}""")
            }
        }
        val lookup = object : AskTitleLookup {
            override suspend fun lookup(pick: AskPick): com.nuvio.tv.domain.model.MetaPreview? = null
        }
        val draft = AskEngine(transport, lookup).recipe(AskConfig(AskProvider.CHATGPT, "sk-test"), "best crime series", AskTaste(leaveOutGenres = listOf("Horror")), today)!!
        assertTrue(draft.series)
        assertEquals(listOf("crime"), draft.allGenres)
        val body = transport.bodies.last()!!
        assertTrue(body.contains("Today is 2026-12-12."))
        assertTrue(body.contains("Genres the viewer leaves out: Horror"))
    }
}
