package com.nuvio.tv.core.scout

import com.nuvio.tv.domain.model.ScoutExclusions
import com.nuvio.tv.domain.model.ScoutPick
import com.nuvio.tv.domain.model.ScoutProfile
import com.nuvio.tv.domain.model.ScoutSettings
import com.nuvio.tv.domain.model.TmdbCollectionFilters
import com.nuvio.tv.domain.model.scoutHistorySignature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScoutMinimumRatingTest {
    private fun pick(rating: Float?) = ScoutPick(1, false, "Title", rating = rating, votes = 1000)
    private fun out(minimum: Float) = ScoutExclusions().withNotForMe(ScoutProfile(settings = ScoutSettings(minRating = minimum)))

    @Test
    fun `the profile's minimum decides, and a title without a rating counts as 6`() {
        assertTrue(out(7f).blocks(pick(6.9f)))
        assertFalse(out(7f).blocks(pick(7f)))
        assertTrue(out(6.5f).blocks(pick(null)))
        assertFalse(out(6f).blocks(pick(0f)))
        assertTrue(ScoutExclusions().blocks(pick(5.9f)))
        assertFalse(out(0f).blocks(pick(2f)))
    }

    @Test
    fun `only a raised minimum is asked of TMDB, and it never lowers what a row asks for`() {
        val row = TmdbCollectionFilters(voteAverageGte = 6.8)
        assertEquals(7.5, row.atLeastRated(7.5f).voteAverageGte!!, 0.001)
        assertEquals(6.8, row.atLeastRated(6.5f).voteAverageGte!!, 0.001)
        assertEquals(row, row.atLeastRated(0f))
        assertEquals(null, TmdbCollectionFilters().atLeastRated(6f).voteAverageGte)
    }

    @Test
    fun `changing the minimum rebuilds the picks, the usual one keeps them`() {
        val usual = scoutHistorySignature(emptyList(), setOf(27))
        assertEquals(usual, scoutHistorySignature(emptyList(), setOf(27), minRating = 6f))
        assertNotEquals(usual, scoutHistorySignature(emptyList(), setOf(27), minRating = 7f))
    }
}
