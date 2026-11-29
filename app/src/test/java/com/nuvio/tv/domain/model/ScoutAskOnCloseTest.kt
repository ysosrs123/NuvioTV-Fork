package com.nuvio.tv.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScoutAskOnCloseTest {
    private fun film(
        alreadyOffered: Boolean = false,
        continuesToNextEpisode: Boolean = false,
        completed: Boolean = true
    ) = scoutAskTargetOnClose(alreadyOffered, continuesToNextEpisode, completed, "tt1", "movie", "Arrival", null, null)

    @Test
    fun `film that ends by itself is asked about`() {
        assertEquals("tt1", film()!!.askKey)
    }

    @Test
    fun `asked only once per player`() {
        assertNull(film(alreadyOffered = true))
    }

    @Test
    fun `not asked when the film was not finished`() {
        assertNull(film(completed = false))
    }

    @Test
    fun `not asked when the player goes on to the next episode`() {
        assertNull(scoutAskTargetOnClose(false, true, true, "tt2", "series", "Show", 1, 2))
    }

    @Test
    fun `end of a season back to details asks about the season`() {
        assertEquals("tt2:1", scoutAskTargetOnClose(false, false, true, "tt2", "series", "Show", 1, 2)!!.askKey)
    }

    @Test
    fun `mid season back to details is not asked`() {
        assertNull(scoutAskTargetOnClose(false, false, true, "tt2", "series", "Show", 1, 1))
    }
}
