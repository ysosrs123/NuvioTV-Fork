package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.ui.screens.detail.NextEpisodeChoice.Kind
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class NextEpisodeChoiceTest {
    /** 21 December 2026, 05:00 in Brisbane. */
    private val clock = Clock.fixed(Instant.parse("2026-12-20T19:00:00Z"), ZoneId.of("Australia/Brisbane"))

    private fun episode(season: Int, number: Int, released: String? = "2026-01-01") = Video(
        id = "$season:$number", title = "", released = released, thumbnail = null, season = season, episode = number, overview = null
    )

    private fun finished(season: Int, number: Int, at: Long = 1_000L) =
        finishedEpisode("tt1", episode(season, number), at)

    private fun half(season: Int, number: Int, at: Long = 1_000L) =
        finished(season, number, at).copy(position = 500L, duration = 1_000L, progressPercent = 50f)

    private fun choose(
        episodes: List<Video>,
        vararg progress: WatchProgress,
        watched: Set<Pair<Int, Int>> = emptySet(),
        showUnaired: Boolean = false,
        latestFirst: Boolean = false,
        default: Video? = null
    ): String {
        val map = progress.associateBy { it.season!! to it.episode!! }
        val latest = if (latestFirst) map.values.maxWithOrNull(compareBy({ it.lastWatched }, { it.season }, { it.episode }))
            else map.values.maxWithOrNull(compareBy({ it.season }, { it.episode }))
        val choice = chooseNextEpisode(episodes, latest, map, watched, latestFirst, showUnaired, default, clock = clock)
        return "${choice.kind} ${choice.videoId}"
    }

    @Test fun `an episode that has not aired is only offered while unaired ones are shown`() {
        val show = listOf(episode(1, 1), episode(1, 2), episode(1, 3, "2026-12-24"))
        listOf(false, true).forEach { latestFirst ->
            assertEquals("CAUGHT_UP 1:2", choose(show, finished(1, 1), finished(1, 2, 2_000L), latestFirst = latestFirst))
            assertEquals("NEXT 1:3", choose(show, finished(1, 1), finished(1, 2, 2_000L), latestFirst = latestFirst, showUnaired = true))
        }
        assertEquals("NEXT 1:2", choose(show, finished(1, 1)))
    }

    @Test fun `a plain date counts from local midnight, a time from that moment`() {
        val first = episode(1, 1)
        assertEquals("NEXT 1:2", choose(listOf(first, episode(1, 2, "2026-12-21")), finished(1, 1)))
        assertEquals("NEXT 1:2", choose(listOf(first, episode(1, 2, "2026-12-20T18:59:00Z")), finished(1, 1)))
        assertEquals("CAUGHT_UP 1:1", choose(listOf(first, episode(1, 2, "2026-12-20T19:30:00Z")), finished(1, 1)))
    }

    @Test fun `a new season comes up seven days before it starts`() {
        fun show(date: String?) = listOf(episode(1, 1), episode(2, 1, date))
        assertEquals("CAUGHT_UP 1:1", choose(show("2026-12-29"), finished(1, 1), showUnaired = true))
        assertEquals("NEXT 2:1", choose(show("2026-12-28"), finished(1, 1), showUnaired = true))
        assertEquals("CAUGHT_UP 1:1", choose(show("2026-12-28"), finished(1, 1)))
        assertEquals("NEXT 2:1", choose(show(null), finished(1, 1), showUnaired = true))
        assertEquals("NEXT 2:1", choose(show("2026-12-01"), finished(1, 1)))
    }

    @Test fun `without a date an episode waits only in a show that has dates`() {
        assertEquals("CAUGHT_UP 1:1", choose(listOf(episode(1, 1), episode(1, 2, null)), finished(1, 1)))
        assertEquals("NEXT 1:2", choose(listOf(episode(1, 1, null), episode(1, 2, null)), finished(1, 1)))
    }

    @Test fun `a show not started yet keeps its first episode`() {
        val coming = listOf(episode(1, 1, "2027-02-01"), episode(1, 2, "2027-02-08"))
        assertEquals("PLAY 1:1", choose(coming))
        assertEquals("PLAY 1:2", choose(coming, default = coming[1]))
    }

    @Test fun `a half watched episode is resumed whatever its date`() {
        val show = listOf(episode(1, 1), episode(1, 2, "2027-02-01"))
        assertEquals("RESUME 1:2", choose(show, finished(1, 1), half(1, 2, 2_000L)))
    }

    @Test fun `everything watched offers the last episode again, never an unaired one`() {
        val show = listOf(episode(1, 1), episode(1, 2), episode(1, 3, "2027-02-01"), episode(1, 4, "2027-02-08"))
        assertEquals("CAUGHT_UP 1:2", choose(show, watched = setOf(1 to 1, 1 to 2)))
        assertEquals("CAUGHT_UP 1:2", choose(show.take(2), finished(1, 1), finished(1, 2)))
    }

    @Test fun `an episode skipped earlier is still offered`() {
        val show = listOf(episode(1, 1), episode(1, 2), episode(1, 3), episode(1, 4, "2027-02-01"))
        assertEquals("NEXT 1:2", choose(show, finished(1, 1), finished(1, 3)))
    }

    @Test fun `episodes finished later end an old half watched one when the tracker leaves them out`() {
        val show = (1..6).map { episode(1, it) }
        val tracker = mapOf((1 to 3) to half(1, 3, 1_000L))
        val watched = setOf(1 to 1, 1 to 2, 1 to 4, 1 to 5)
        val marks = mapOf((1 to 1) to 100L, (1 to 2) to 200L, (1 to 4) to 2_000L, (1 to 5) to 3_000L, (1 to 6) to 4_000L)

        val filled = withFinishedMarks(tracker, marks, watched, show, "tt1")

        assertEquals(setOf(1 to 1, 1 to 2, 1 to 3, 1 to 4, 1 to 5), filled.keys)
        assertEquals("NEXT 1:6", choose(show, *filled.values.toTypedArray(), watched = watched))
        assertEquals("NEXT 1:6", choose(show, *filled.values.toTypedArray(), watched = watched, latestFirst = true))
    }

    /** Continue watching seeds its next up with the mark made last, a whole season marked in one go included. */
    @Test fun `a whole season marked as watched moves Play on as it moves Continue watching`() {
        val show = (1..2).map { episode(1, it) } + (1..2).map { episode(2, it) } + (1..6).map { episode(3, it) }
        val lastWeek = (1..5).map { finished(3, it, 1_000L + it) }.associateBy { it.season!! to it.episode!! }
        val marks = mapOf((1 to 1) to 9_000L, (1 to 2) to 9_000L)
        val watched = lastWeek.keys + marks.keys

        val filled = withFinishedMarks(lastWeek, marks, watched, show, "tt1").values.toTypedArray()

        assertEquals("NEXT 2:1", choose(show, *filled, watched = watched, latestFirst = true))
        assertEquals("NEXT 3:6", choose(show, *filled, watched = watched))
    }

    @Test fun `own marks never replace newer progress or what the tracker has finished`() {
        val show = listOf(episode(1, 1), episode(1, 2))
        val tracker = mapOf((1 to 1) to finished(1, 1, 500L), (1 to 2) to half(1, 2, 3_000L))
        val marks = mapOf((1 to 1) to 900L, (1 to 2) to 2_000L)

        assertSame(tracker, withFinishedMarks(tracker, marks, setOf(1 to 1, 1 to 2), show, "tt1"))
        assertSame(tracker, withFinishedMarks(tracker, mapOf((1 to 2) to 9_000L), emptySet(), show, "tt1"))
    }
}
