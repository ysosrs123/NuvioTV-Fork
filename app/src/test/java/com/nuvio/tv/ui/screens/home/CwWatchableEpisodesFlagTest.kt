package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.data.mediaserver.ServerItemRef
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CwWatchableEpisodesFlagTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-30T10:00:00Z"), ZoneOffset.UTC)

    private fun episode(
        season: Int,
        number: Int,
        released: String? = "2026-11-01",
        available: Boolean? = null,
        id: String = "tt1:$season:$number"
    ) = CwVideoSummary(
        id = id, title = "Episode $number", released = released, thumbnail = null,
        season = season, episode = number, overview = null, available = available
    )

    private fun summary(videos: List<CwVideoSummary>) = CwMetaSummary(
        id = "tt1", name = "Show", poster = null, backdropUrl = null, logo = null, description = null,
        genres = emptyList(), releaseInfo = null, imdbRating = null, language = null, country = null,
        videos = videos
    )

    private fun List<CwVideoSummary>.watchable() =
        summary(this).watchableEpisodes(clock).map { it.season to it.episode }

    @Test
    fun `aired episode flagged by the addon is next up`() {
        val videos = listOf(
            episode(2, 4),
            episode(2, 5, released = "2026-11-27T05:00:00.000Z", available = false),
            episode(2, 6, released = "2026-12-04T05:00:00.000Z", available = false)
        )
        assertEquals(listOf(2 to 4, 2 to 5), videos.watchable())
    }

    @Test
    fun `flagged episode without a usable date stays out`() {
        val videos = listOf(episode(1, 1), episode(1, 2, released = null, available = false))
        assertEquals(listOf(1 to 1), videos.watchable())
    }

    @Test
    fun `aired season opener flagged by the addon keeps its season`() {
        val videos = listOf(
            episode(1, 1),
            episode(2, 1, released = "2026-11-27", available = false),
            episode(2, 2, released = "2026-11-28")
        )
        assertEquals(listOf(1 to 1, 2 to 1, 2 to 2), videos.watchable())
    }

    @Test
    fun `date only episode flagged by the addon waits for the next utc day`() {
        val videos = listOf(episode(1, 1), episode(1, 2, released = "2026-11-30", available = false))
        assertEquals(listOf(1 to 1), videos.watchable())
    }

    @Test
    fun `upcoming episode flagged by the addon still sets the recheck time`() {
        val now = Instant.parse("2026-11-30T10:00:00Z")
        val airs = Instant.parse("2026-12-04T05:00:00Z")
        val videos = listOf(episode(1, 1), episode(1, 2, released = airs.toString(), available = false))
        assertEquals(airs.toEpochMilli(), summary(videos).earliestUpcomingEpisodeMs(now))
    }

    @Test
    fun `date only episode flagged by the addon is rechecked when the flag gives way`() {
        val now = Instant.parse("2026-11-30T10:00:00Z")
        val flagged = listOf(episode(1, 1), episode(1, 2, released = "2026-11-30", available = false))
        assertEquals(Instant.parse("2026-12-01T00:00:00Z").toEpochMilli(), summary(flagged).earliestUpcomingEpisodeMs(now))
        val later = listOf(episode(1, 1), episode(1, 2, released = "2026-12-04", available = false))
        assertEquals(Instant.parse("2026-12-05T00:00:00Z").toEpochMilli(), summary(later).earliestUpcomingEpisodeMs(now))
    }

    @Test
    fun `unflagged date only episode keeps its utc midnight recheck time`() {
        val now = Instant.parse("2026-11-30T10:00:00Z")
        val videos = listOf(episode(1, 1), episode(1, 2, released = "2026-12-04"))
        assertEquals(Instant.parse("2026-12-04T00:00:00Z").toEpochMilli(), summary(videos).earliestUpcomingEpisodeMs(now))
        assertNull(summary(listOf(episode(1, 1), episode(1, 2, released = "2026-11-30"))).earliestUpcomingEpisodeMs(now))
    }

    @Test
    fun `missing media server episode sets no recheck time`() {
        val now = Instant.parse("2026-11-30T10:00:00Z")
        val videos = listOf(
            episode(1, 1, id = ServerItemRef("jf1", "e1").encode()),
            episode(1, 2, released = "2026-12-04T05:00:00Z", available = false, id = ServerItemRef("jf1", "e2").encode())
        )
        assertNull(summary(videos).earliestUpcomingEpisodeMs(now))
    }

    @Test
    fun `upcoming season opener flagged by the addon still sets a recheck time`() {
        val addon = listOf(episode(1, 1), episode(2, 1, released = "2999-01-01", available = false))
        assertNotNull(summary(addon).earliestUpcomingSeasonMs())
        val server = listOf(
            episode(1, 1, id = ServerItemRef("jf1", "e1").encode()),
            episode(2, 1, released = "2999-01-01", available = false, id = ServerItemRef("jf1", "s2e1").encode())
        )
        assertNull(summary(server).earliestUpcomingSeasonMs())
    }

    @Test
    fun `missing episode on a media server stays out after it aired`() {
        val videos = listOf(
            episode(1, 1, id = ServerItemRef("jf1", "e1").encode()),
            episode(1, 2, available = false, id = ServerItemRef("jf1", "e2").encode())
        )
        assertEquals(listOf(1 to 1), videos.watchable())
    }
}
