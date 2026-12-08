package com.nuvio.tv.core.tmdb

import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FilmographyRankingTest {
    @Test
    fun aWellKnownFilmRanksAboveAPerfectScoreFromOneVote() {
        val known = weightedVoteScore(7.4, 25_000)
        val oneVote = weightedVoteScore(10.0, 1)
        assertTrue(known > oneVote)
        assertEquals(7.4, known, 0.01)
        assertEquals(6.04, oneVote, 0.01)
    }

    @Test
    fun moreVotesAtTheSameAverageRankHigher() {
        assertTrue(weightedVoteScore(8.0, 5_000) > weightedVoteScore(8.0, 50))
    }

    @Test
    fun aLittleKnownButWellLikedFilmStillBeatsAPoorlyRatedHit() {
        assertTrue(weightedVoteScore(8.2, 400) > weightedVoteScore(5.1, 20_000))
    }

    @Test
    fun titlesWithoutVotesRankLast() {
        assertEquals(0.0, weightedVoteScore(null, 300), 0.0)
        assertEquals(0.0, weightedVoteScore(9.0, 0), 0.0)
        assertEquals(0.0, weightedVoteScore(9.0, null), 0.0)
        assertTrue(weightedVoteScore(2.0, 3) > weightedVoteScore(9.0, 0))
    }

    private fun credit(id: String, year: String?, votes: Int?) = MetaPreview(
        id = id,
        type = ContentType.MOVIE,
        name = id,
        poster = null,
        posterShape = PosterShape.POSTER,
        background = null,
        logo = null,
        description = null,
        releaseInfo = year,
        imdbRating = null,
        genres = emptyList(),
        voteCount = votes
    )

    @Test
    fun filmographyIsNewestFirstWithLittleKnownTitlesLast() {
        val credits = listOf(
            credit("old-hit", "1999", 12_000),
            credit("new-short", "2026", 1),
            credit("new-film", "2025", 3_400),
            credit("no-votes", "2024", null),
            credit("mid-film", "2010", 20),
            credit("old-concert", "2001", 19),
            credit("no-year", null, 500)
        )
        assertEquals(
            listOf("new-film", "mid-film", "old-hit", "no-year", "new-short", "no-votes", "old-concert"),
            credits.newestFirstObscureLast(currentYear = 2027).map { it.id }
        )
    }

    @Test
    fun upcomingAndThisYearsTitlesStayWithTheWellKnownOnes() {
        val credits = listOf(
            credit("old-hit", "1999", 12_000),
            credit("upcoming", "2027", 0),
            credit("this-year", "2026", 3),
            credit("last-year-short", "2025", 2),
            credit("no-votes-no-year", null, null)
        )
        assertEquals(
            listOf("upcoming", "this-year", "old-hit", "last-year-short", "no-votes-no-year"),
            credits.newestFirstObscureLast(currentYear = 2026).map { it.id }
        )
    }

    @Test
    fun yearIsReadFromTheStartOfTheReleaseText() {
        assertEquals(2019, filmographyYear(" 2019-2023"))
        assertEquals(0, filmographyYear("soon"))
        assertEquals(0, filmographyYear(null))
    }
}
