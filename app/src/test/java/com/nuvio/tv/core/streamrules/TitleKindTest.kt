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
