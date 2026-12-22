package com.nuvio.tv.domain.model

import com.nuvio.tv.data.mediaserver.ServerItemRef
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchableEpisodesFlagTest {
    private val clock = Clock.fixed(Instant.parse("2026-11-30T10:00:00Z"), ZoneOffset.UTC)

    private fun episode(
        season: Int,
        number: Int,
        released: String? = "2026-11-01",
        available: Boolean? = null,
        id: String = "tt1:$season:$number"
    ) = Video(
        id = id, title = "Episode $number", released = released, thumbnail = null,
        season = season, episode = number, overview = null, available = available
    )

    private fun List<Video>.watchable() =
        watchableEpisodes(clock).map { it.season to it.episode }

    @Test
    fun `aired episode flagged by the addon is watchable`() {
        val videos = listOf(
            episode(2, 4),
            episode(2, 5, released = "2026-11-27T05:00:00.000Z", available = false),
            episode(2, 6, released = "2026-12-04T05:00:00.000Z", available = false)
        )
        assertEquals(listOf(2 to 4, 2 to 5), videos.watchable())
    }

    @Test
    fun `flagged episode without a usable date stays out`() {
        val videos = listOf(
            episode(1, 1),
            episode(1, 2, released = null, available = false),
            episode(1, 3, released = "TBA", available = false)
        )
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
        val videos = listOf(
            episode(1, 1),
            episode(1, 2, released = "2026-11-29", available = false),
            episode(1, 3, released = "2026-11-30", available = false)
        )
        assertEquals(listOf(1 to 1, 1 to 2), videos.watchable())
    }

    @Test
    fun `missing episode on a media server stays out after it aired`() {
        val missing = episode(1, 2, available = false, id = ServerItemRef("jf1", "e2").encode())
        val videos = listOf(episode(1, 1, id = ServerItemRef("jf1", "e1").encode()), missing)
        assertEquals(listOf(1 to 1), videos.watchable())
        assertTrue(missing.isFlaggedUnavailable())
    }

    @Test
    fun `remembered list picks up a flagged episode once its flag gives way`() {
        val meta = Meta(
            id = "tt1", type = ContentType.SERIES, name = "Show", poster = null, posterShape = PosterShape.POSTER,
            background = null, logo = null, description = null, releaseInfo = null, imdbRating = null,
            genres = emptyList(), runtime = null, director = emptyList(), cast = emptyList(),
            videos = listOf(
                episode(1, 1),
                episode(1, 2, released = "2026-11-30", available = false)
            ),
            country = null, awards = null, language = null, links = emptyList()
        )
        fun at(instant: String) = Clock.fixed(Instant.parse(instant), ZoneOffset.UTC)

        assertEquals(listOf(1 to 1), meta.watchableEpisodes(clock).map { it.season to it.episode })
        assertEquals(
            listOf(1 to 1, 1 to 2),
            meta.watchableEpisodes(at("2026-12-01T00:00:01Z")).map { it.season to it.episode }
        )
    }

    @Test
    fun `remembered list picks up an episode once it is released`() {
        val meta = Meta(
            id = "tt1", type = ContentType.SERIES, name = "Show", poster = null, posterShape = PosterShape.POSTER,
            background = null, logo = null, description = null, releaseInfo = null, imdbRating = null,
            genres = emptyList(), runtime = null, director = emptyList(), cast = emptyList(),
            videos = listOf(
                episode(1, 1),
                episode(1, 2, released = "2026-11-30T20:00:00Z")
            ),
            country = null, awards = null, language = null, links = emptyList()
        )

        assertEquals(listOf(1 to 1), meta.watchableEpisodes(clock).map { it.season to it.episode })
        assertEquals(
            listOf(1 to 1, 1 to 2),
            meta.watchableEpisodes(Clock.fixed(Instant.parse("2026-11-30T20:00:01Z"), ZoneOffset.UTC))
                .map { it.season to it.episode }
        )
    }

    @Test
    fun `video flag uses the air date`() {
        assertFalse(episode(1, 1, released = "2020-01-01", available = false).isFlaggedUnavailable())
        assertTrue(episode(1, 1, released = "2999-01-01", available = false).isFlaggedUnavailable())
        assertTrue(episode(1, 1, released = null, available = false).isFlaggedUnavailable())
    }
}
