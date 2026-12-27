package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceSwitchSpotTest {
    private val film = 6_133_000L

    private fun spot(
        player: Long?, pending: Long? = null, shown: Long? = null, duration: Long = film,
        sameTitle: Boolean = true, live: Boolean = false, otherClip: Boolean = false
    ) = SourceSwitchSpot.choose(sameTitle, live, otherClip, player, pending, shown, duration)

    @Test
    fun `a change of source goes on where the picture was, also late in the film`() {
        listOf(50, 89, 92, 99).forEach { percent ->
            val at = film * percent / 100
            assertEquals("$percent %", at, spot(player = at))
        }
    }

    @Test
    fun `another episode starts from its own progress`() {
        assertNull(spot(player = film / 2, sameTitle = false))
        assertFalse(SourceSwitchSpot.sameEpisode("tt1:1:2", 1, 2, "tt1:1:3", 1, 3))
        assertFalse(SourceSwitchSpot.sameEpisode("a", null, null, "b", null, null))
    }

    @Test
    fun `the same episode in the episode panel keeps the spot`() {
        assertTrue(SourceSwitchSpot.sameEpisode("tt1:1:2", 1, 2, "tt1:1:2", 1, 2))
        assertTrue(SourceSwitchSpot.sameEpisode("kitsu:5:2", 1, 2, "tt1:1:2", 1, 2))
        assertTrue(SourceSwitchSpot.sameEpisode("tt1:1:2", 1, 2, null, null, null))
    }

    @Test
    fun `a live channel, a notice clip and an ended film keep the usual start`() {
        assertNull(spot(player = 90_000L, live = true))
        assertNull(spot(player = 3_000L, otherClip = true))
        assertNull(spot(player = film))
        assertNull(spot(player = film - 1_000L))
    }

    @Test
    fun `a player that stopped or has not started gives the position it was meant for`() {
        assertEquals(700_000L, spot(player = 0L, pending = 700_000L, shown = 5L))
        assertEquals(800_000L, spot(player = null, shown = 800_000L, duration = 0L))
        assertNull(spot(player = 0L))
    }

    @Test
    fun `a much shorter file starts at its beginning`() {
        val at = spot(player = film * 92 / 100)!!
        assertTrue(PlayerStartPosition.pastTheEnd(at, durationMs = film / 2))
        assertFalse(PlayerStartPosition.pastTheEnd(at, durationMs = film - 60_000L))
    }
}
