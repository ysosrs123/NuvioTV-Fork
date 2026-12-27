package com.nuvio.tv.core.streamrules

import com.nuvio.tv.domain.model.Video
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TitleKindTest {
    @Test
    fun `anime by type, genre or catalogue id`() {
        assertTrue(TitleKind.isAnime("anime", null, "tt1"))
        assertTrue(TitleKind.isAnime("series", listOf("Action", " anime "), "tt1"))
        assertTrue(TitleKind.isAnime("series", null, "kitsu:123"))
        assertTrue(TitleKind.isAnime(null, null, "MAL:5"))
        assertFalse(TitleKind.isAnime("series", listOf("Animation"), "tt0903747"))
        assertFalse(TitleKind.isAnime(null, null, null))
    }

    @Test
    fun `an episode picked by hand brings its own length, one without a length keeps the show's`() {
        fun ep(minutes: Int?) = Video(id = "x", title = "", released = null, thumbnail = null, season = 1, episode = 1, overview = null, runtime = minutes)
        assertEquals(22, TitleKind.minutesFor(ep(22), 60))
        assertEquals(60, TitleKind.minutesFor(ep(null), 60))
        assertEquals(60, TitleKind.minutesFor(ep(0), 60))
        assertEquals(60, TitleKind.minutesFor(null, 60))
        assertNull(TitleKind.minutesFor(ep(null), null))
    }

    @Test
    fun `every place that changes the episode in the player follows its length`() {
        val player = listOf(java.io.File("src/main/java"), java.io.File("app/src/main/java")).first { it.isDirectory }
            .resolve("com/nuvio/tv/ui/screens/player/PlayerRuntimeControllerStreams.kt").readLines()
        val changes = player.indices.filter { player[it].trimStart().startsWith("currentEpisode = targetVideo") }
        assertEquals(2, changes.size)
        changes.forEach { assertEquals("followEpisodeLength(targetVideo)", player[it + 1].trim()) }
    }

    @Test
    fun `a season with an episode still to come is airing`() {
        val now = Instant.parse("2026-12-20T00:00:00Z")
        fun ep(season: Int, released: String?) = Video(id = "x:$season", title = "", released = released, thumbnail = null, season = season, episode = 1, overview = null)
        val episodes = listOf(ep(1, "2025-01-01"), ep(2, "2026-12-01"), ep(2, "2027-01-05T02:00:00Z"))
        assertEquals(2, TitleKind.airingSeason(2, episodes, now))
        assertNull(TitleKind.airingSeason(1, episodes, now))
        assertNull(TitleKind.airingSeason(2, listOf(ep(2, null)), now))
        assertNull(TitleKind.airingSeason(null, episodes, now))
    }
}
