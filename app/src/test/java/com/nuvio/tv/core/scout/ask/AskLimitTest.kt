package com.nuvio.tv.core.scout.ask

import com.nuvio.tv.core.ratinglimit.RatingLimit
import com.nuvio.tv.core.ratinglimit.RatingLimitGate
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.domain.model.PosterShape
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class AskLimitTest {
    private fun item(id: String, series: Boolean = false) = AskItem(
        MetaPreview(
            id = id,
            type = if (series) ContentType.SERIES else ContentType.MOVIE,
            name = id,
            poster = null,
            posterShape = PosterShape.POSTER,
            background = null,
            logo = null,
            description = null,
            releaseInfo = null,
            imdbRating = null,
            genres = emptyList()
        ),
        ""
    )

    private fun gate(limit: RatingLimit?, tooOld: Set<String> = emptySet()): RatingLimitGate = mockk {
        every { activeLimit() } returns limit
        coEvery { keepFitting(any(), any<List<AskItem>>(), any(), any()) } answers {
            val idOf = arg<(AskItem) -> Pair<String, String>>(3)
            secondArg<List<AskItem>>().filterNot { idOf(it).first in tooOld }
        }
    }

    @Test
    fun `a profile without a limit gets the answer as it is, with no rating lookups`() = runTest {
        val answer = AskOutcome.Answer("Row", listOf(item("tmdb:1"), item("tmdb:2", series = true)), listOf(item("tmdb:3")))
        val gate = gate(null)
        assertEquals(answer, gate.fitting(answer))
        coVerify(exactly = 0) { gate.keepFitting(any(), any<List<AskItem>>(), any(), any()) }
    }

    @Test
    fun `a limited profile only gets the titles that fit, picks and held ones alike`() = runTest {
        val answer = AskOutcome.Answer("Row", listOf(item("tmdb:1"), item("tmdb:2", series = true)), listOf(item("tmdb:3"), item("tmdb:4")))
        val fitted = gate(RatingLimit.PG, tooOld = setOf("tmdb:2", "tmdb:4")).fitting(answer) as AskOutcome.Answer
        assertEquals(listOf("tmdb:1"), fitted.items.map { it.meta.id })
        assertEquals(listOf("tmdb:3"), fitted.held.map { it.meta.id })
        assertEquals("Row", fitted.rowName)
    }

    @Test
    fun `an answer with nothing that fits reads as nothing found`() = runTest {
        val answer = AskOutcome.Answer("Row", listOf(item("tmdb:1")), listOf(item("tmdb:2")))
        assertEquals(AskOutcome.Failed(AskFailure.NOTHING_FOUND), gate(RatingLimit.YOUNG, tooOld = setOf("tmdb:1", "tmdb:2")).fitting(answer))
    }

    @Test
    fun `saved row titles are checked under the same limit`() = runTest {
        val metas = listOf(item("tmdb:1").meta, item("tmdb:2").meta)
        val gate: RatingLimitGate = mockk {
            every { activeLimit() } returns RatingLimit.TEEN
            coEvery { keepFitting(RatingLimit.TEEN, any<List<MetaPreview>>(), false, any()) } answers { secondArg<List<MetaPreview>>().take(1) }
        }
        assertEquals(listOf("tmdb:1"), gate.keepAllowed(metas) { it.id to it.apiType }.map { it.id })
        assertEquals(metas, gate(null).keepAllowed(metas) { it.id to it.apiType })
    }
}
