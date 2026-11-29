package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.core.util.parseEpisodeReleaseInstant
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.watchableEpisodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

class SeriesWatchedBadgeTest {

    private val today: LocalDate = LocalDate.now(ZoneOffset.UTC)
    private val past = today.minusDays(30).toString()
    private val future = today.plusDays(30).toString()

    private fun episode(
        season: Int?,
        episode: Int?,
        released: String? = past,
        available: Boolean? = null
    ) = Video(
        id = "tt1:$season:$episode",
        title = "Episode $episode",
        released = released,
        thumbnail = null,
        season = season,
        episode = episode,
        overview = null,
        available = available
    )

    private fun progress(season: Int, episode: Int, completed: Boolean) = WatchProgress(
        contentId = "tt1",
        contentType = "series",
        name = "Show",
        poster = null,
        backdrop = null,
        logo = null,
        videoId = "tt1:$season:$episode",
        season = season,
        episode = episode,
        episodeTitle = null,
        position = if (completed) 1_000L else 100L,
        duration = 1_000L,
        lastWatched = 1L
    )

    private fun oldBadge(
        videos: List<Video>,
        watched: Set<Pair<Int, Int>>,
        progressMap: Map<Pair<Int, Int>, WatchProgress>
    ): Boolean? {
        val episodes = videos.watchableEpisodes()
        if (episodes.isEmpty()) return null
        return episodes.all { video ->
            val key = video.season!! to video.episode!!
            key in watched || progressMap[key]?.isCompleted() == true
        }
    }

    private fun newBadge(
        videos: List<Video>,
        watched: Set<Pair<Int, Int>>,
        progressMap: Map<Pair<Int, Int>, WatchProgress>,
        lookup: WatchableEpisodesLookup = WatchableEpisodesLookup()
    ): Boolean? = seriesFullyWatched(lookup.watchableEpisodes(videos), watched, progressMap)

    private fun mixedShow(): List<Video> = buildList {
        add(episode(0, 1))
        add(episode(null, null))
        for (e in 1..10) add(episode(1, e))
        for (e in 1..10) add(episode(2, e, released = "${past}T08:00:00.000Z"))
        add(episode(2, 11, available = false))
        for (e in 1..5) add(episode(3, e, released = if (e <= 3) past else future))
        add(episode(3, 6, released = null))
        add(episode(3, 7, released = "soon"))
        add(episode(3, 8, released = ""))
        for (e in 1..4) add(episode(4, e, released = future))
        for (e in 1..4) add(episode(5, e, available = if (e == 1) false else null))
    }

    @Test
    fun `no watchable episodes leaves the badge alone`() {
        assertNull(newBadge(emptyList(), emptySet(), emptyMap()))
        assertNull(newBadge(listOf(episode(0, 1), episode(1, 1, released = future)), setOf(0 to 1), emptyMap()))
    }

    @Test
    fun `watchable episodes match the plain list`() {
        val videos = mixedShow()
        assertEquals(videos.watchableEpisodes(), WatchableEpisodesLookup().watchableEpisodes(videos))
    }

    @Test
    fun `badge matches the old calculation`() {
        val videos = mixedShow()
        val watchable = videos.watchableEpisodes().map { it.season!! to it.episode!! }
        val allWatched = watchable.toSet()
        val completedLast = mapOf(watchable.last() to progress(watchable.last().first, watchable.last().second, true))
        val startedLast = mapOf(watchable.last() to progress(watchable.last().first, watchable.last().second, false))
        val cases = listOf(
            emptySet<Pair<Int, Int>>() to emptyMap<Pair<Int, Int>, WatchProgress>(),
            allWatched to emptyMap(),
            (allWatched - watchable.last()) to emptyMap(),
            (allWatched - watchable.last()) to completedLast,
            (allWatched - watchable.last()) to startedLast,
            (allWatched - watchable.first()) to completedLast,
            (allWatched + (4 to 1) + (9 to 9)) to emptyMap()
        )
        val lookup = WatchableEpisodesLookup()
        cases.forEachIndexed { index, (watched, progressMap) ->
            assertEquals("case $index", oldBadge(videos, watched, progressMap), newBadge(videos, watched, progressMap, lookup))
        }
        assertEquals(true, newBadge(videos, allWatched, emptyMap(), lookup))
        assertEquals(true, newBadge(videos, allWatched - watchable.last(), completedLast, lookup))
        assertEquals(false, newBadge(videos, allWatched - watchable.last(), startedLast, lookup))
    }

    @Test
    fun `long show parses each release date once`() {
        val videos = buildList {
            for (season in 1..50) {
                for (number in 1..100) {
                    add(episode(season, number, released = today.minusDays((season * 100 + number).toLong()).toString()))
                }
            }
        }
        var parses = 0
        val lookup = WatchableEpisodesLookup { raw ->
            parses++
            parseEpisodeReleaseInstant(raw, ZoneId.systemDefault())
        }
        val watched = videos.map { it.season!! to it.episode!! }.toSet()

        assertEquals(true, newBadge(videos, watched, emptyMap(), lookup))
        assertEquals(5_000, parses)

        repeat(20) { assertEquals(false, newBadge(videos, watched - (50 to 100), emptyMap(), lookup)) }
        assertEquals(5_000, parses)
        assertEquals(oldBadge(videos, watched, emptyMap()), newBadge(videos, watched, emptyMap(), lookup))
    }

    @Test
    fun `dates that cannot be read are not parsed again`() {
        val videos = (1..200).map { episode(1, it, released = "TBA $it") }
        var parses = 0
        val lookup = WatchableEpisodesLookup { raw ->
            parses++
            parseEpisodeReleaseInstant(raw, ZoneId.systemDefault())
        }
        repeat(5) { assertEquals(200, lookup.watchableEpisodes(videos).size) }
        assertEquals(200, parses)
    }

    @Test
    fun `big watched list of other titles does not change the badge`() {
        val videos = (1..24).map { episode(1, it) }
        val others = buildSet { for (s in 100..309) for (e in 1..100) add(s to e) }
        val otherProgress = others.take(4_000).associateWith { progress(it.first, it.second, true) }
        assertEquals(21_000, others.size)

        val own = videos.map { it.season!! to it.episode!! }.toSet()
        assertEquals(false, newBadge(videos, others, otherProgress))
        assertEquals(true, newBadge(videos, others + own, otherProgress))
        assertEquals(false, newBadge(videos, others + own - (1 to 24), otherProgress))
        assertEquals(
            true,
            newBadge(videos, others + own - (1 to 24), otherProgress + ((1 to 24) to progress(1, 24, true)))
        )
        assertEquals(oldBadge(videos, others + own, otherProgress), newBadge(videos, others + own, otherProgress))
    }

    @Test
    fun `an episode counts once its release time has passed`() {
        val release = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val videos = listOf(episode(1, 1), episode(1, 2, released = release.toString()))
        val lookup = WatchableEpisodesLookup()

        assertEquals(1, lookup.watchableEpisodes(videos, now = release.minusSeconds(60)).size)
        assertEquals(2, lookup.watchableEpisodes(videos, now = release.plusSeconds(60)).size)
    }

    @Test
    fun `a new episode list is read afresh`() {
        var parses = 0
        val lookup = WatchableEpisodesLookup { raw ->
            parses++
            parseEpisodeReleaseInstant(raw, ZoneId.systemDefault())
        }
        val first = listOf(episode(1, 1), episode(1, 2, released = future))
        val second = listOf(episode(1, 1), episode(1, 2, released = past), episode(1, 3, released = future))

        assertEquals(listOf(1), lookup.watchableEpisodes(first).map { it.episode })
        assertEquals(listOf(1, 2), lookup.watchableEpisodes(second).map { it.episode })
        assertEquals(4, parses)
    }
}
