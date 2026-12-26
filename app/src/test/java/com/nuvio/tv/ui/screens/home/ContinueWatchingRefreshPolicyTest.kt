package com.nuvio.tv.ui.screens.home

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinueWatchingRefreshPolicyTest {
    private val now = Instant.parse("2026-10-18T10:00:00Z").toEpochMilli()
    private val hour = 60L * 60 * 1000
    private val day = 24 * hour

    @Test
    fun `stored episode list is fetched again after six hours`() {
        val refreshAt = cwMetaRefreshDueAtMs(nextEpisodeAirMs = null, nowMs = now)

        assertFalse(shouldRefreshCwMeta(refreshAt, now + 6 * hour - 1, playerOpen = false))
        assertTrue(shouldRefreshCwMeta(refreshAt, now + 6 * hour, playerOpen = false))
    }

    @Test
    fun `stored episode list is fetched again once its next episode has aired`() {
        val airsAt = now + 2 * hour
        val refreshAt = cwMetaRefreshDueAtMs(nextEpisodeAirMs = airsAt, nowMs = now)

        assertEquals(airsAt, refreshAt)
        assertFalse(shouldRefreshCwMeta(refreshAt, airsAt - 1, playerOpen = false))
        assertTrue(shouldRefreshCwMeta(refreshAt, airsAt, playerOpen = false))
    }

    @Test
    fun `an air date further out than six hours does not delay the refresh`() {
        val refreshAt = cwMetaRefreshDueAtMs(nextEpisodeAirMs = now + 3 * day, nowMs = now)

        assertEquals(now + 6 * hour, refreshAt)
    }

    @Test
    fun `an air date already passed falls back to six hours`() {
        val refreshAt = cwMetaRefreshDueAtMs(nextEpisodeAirMs = now - hour, nowMs = now)

        assertEquals(now + 6 * hour, refreshAt)
    }

    @Test
    fun `film details stay fresh for 30 days, an ended show for 7, a running show until its next episode`() {
        assertEquals(now + 30 * day, cwMetaKeepUntilMs(isFilm = true, ended = false, nextEpisodeAirMs = now + hour, nowMs = now))
        assertEquals(now + 7 * day, cwMetaKeepUntilMs(isFilm = false, ended = true, nextEpisodeAirMs = null, nowMs = now))
        assertEquals(now + 2 * hour, cwMetaKeepUntilMs(isFilm = false, ended = false, nextEpisodeAirMs = now + 2 * hour, nowMs = now))
        assertEquals(now + 6 * hour, cwMetaKeepUntilMs(isFilm = false, ended = false, nextEpisodeAirMs = null, nowMs = now))
    }

    @Test
    fun `a running show read back from storage is fetched again at once, films and ended shows keep their time`() {
        val running = summary(status = "Continuing", videos = listOf(episode(1, 1, "2026-10-01")))
        val ended = summary(status = "Ended", videos = listOf(episode(1, 1, "2026-10-01")))

        assertEquals(now, cwStoredMetaRefreshAtMs("series:tt1", running, now + 5 * hour, now))
        assertEquals(now + 7 * day, cwStoredMetaRefreshAtMs("series:tt2", ended, now + 7 * day, now))
        assertEquals(now + 30 * day, cwStoredMetaRefreshAtMs("movie:tt3", running, now + 30 * day, now))
    }

    @Test
    fun `details for another title are recognised, other id kinds are not judged`() {
        assertTrue(cwMetaIsOtherTitle("tt10370710", "tt6763664"))
        assertTrue(cwMetaIsOtherTitle("tmdb:103516", "tmdb:72844"))
        assertFalse(cwMetaIsOtherTitle("tt6763664", "tt6763664"))
        assertFalse(cwMetaIsOtherTitle("tt6763664", "tmdb:72844"))
        assertFalse(cwMetaIsOtherTitle("kitsu:1", "tt6763664"))
        assertFalse(cwMetaIsOtherTitle(null, "tt6763664"))
    }

    @Test
    fun `episode list without a refresh time is fetched again`() {
        assertTrue(shouldRefreshCwMeta(refreshAtMs = null, nowMs = now, playerOpen = false))
    }

    @Test
    fun `no refresh while the player is open`() {
        assertFalse(shouldRefreshCwMeta(refreshAtMs = now - day, nowMs = now, playerOpen = true))
        assertFalse(shouldRefreshCwMeta(refreshAtMs = null, nowMs = now, playerOpen = true))
    }

    @Test
    fun `caught up show without a future date is checked again after one day`() {
        assertEquals(now + day, caughtUpRecheckAtMs(nextReleaseMs = null, ended = false, nowMs = now))
    }

    @Test
    fun `caught up show with a past release date is checked again after one day`() {
        assertEquals(now + day, caughtUpRecheckAtMs(nextReleaseMs = now - hour, ended = false, nowMs = now))
    }

    @Test
    fun `caught up show is checked again at its next known release`() {
        val airsAt = now + 3 * day
        assertEquals(airsAt, caughtUpRecheckAtMs(nextReleaseMs = airsAt, ended = false, nowMs = now))
        assertEquals(airsAt, caughtUpRecheckAtMs(nextReleaseMs = airsAt, ended = true, nowMs = now))
    }

    @Test
    fun `ended show without a future date keeps the weekly check`() {
        assertEquals(now + 7 * day, caughtUpRecheckAtMs(nextReleaseMs = null, ended = true, nowMs = now))
    }

    @Test
    fun `ended status is recognised`() {
        assertTrue(isEndedSeriesStatus("Ended"))
        assertTrue(isEndedSeriesStatus(" canceled "))
        assertTrue(isEndedSeriesStatus("Cancelled"))
        assertFalse(isEndedSeriesStatus("Continuing"))
        assertFalse(isEndedSeriesStatus("Returning Series"))
        assertFalse(isEndedSeriesStatus(null))
    }

    @Test
    fun `episode list recheck uses status and known dates`() {
        val running = summary(status = "Continuing", videos = listOf(episode(1, 1, "2026-10-01")))
        val ended = summary(status = "Ended", videos = listOf(episode(1, 1, "2026-10-01")))
        val upcoming = summary(
            status = "Continuing",
            videos = listOf(episode(1, 1, "2026-10-01"), episode(1, 2, "2026-10-20T01:00:00Z"))
        )

        assertEquals(now + day, running.caughtUpRecheckMs(now))
        assertEquals(now + 7 * day, ended.caughtUpRecheckMs(now))
        assertEquals(Instant.parse("2026-10-20T01:00:00Z").toEpochMilli(), upcoming.caughtUpRecheckMs(now))
    }

    @Test
    fun `an episode missing on the media server sets no recheck time`() {
        val airsAt = Instant.parse("2026-10-20T01:00:00Z")
        val missing = episode(1, 2, airsAt.toString()).copy(
            id = com.nuvio.tv.data.mediaserver.ServerItemRef("c1", "e2").encode(),
            available = false
        )
        val meta = summary(status = "Continuing", videos = listOf(episode(1, 1, "2026-10-01"), missing))
        val flagged = meta.copy(videos = listOf(episode(1, 1, "2026-10-01"), missing.copy(id = "tt-test:1:2")))

        assertNull(meta.earliestRevalidationMs(Instant.ofEpochMilli(now), showUnairedNextUp = false))
        assertEquals(
            airsAt.toEpochMilli(),
            flagged.earliestRevalidationMs(Instant.ofEpochMilli(now), showUnairedNextUp = false)
        )
    }

    @Test
    fun `older shows are looked up again once their check again time has passed`() {
        val validated = setOf("due", "fresh")
        val fresh = setOf("fresh")

        val due = olderSeedsDueAgain(
            processedContentIds = setOf("due", "fresh", "never-validated"),
            hasBeenValidated = { it in validated },
            isValidationFresh = { it in fresh }
        )

        assertEquals(setOf("due"), due)
    }

    private fun summary(status: String?, videos: List<CwVideoSummary>) = CwMetaSummary(
        id = "tt-test",
        name = "Show",
        poster = null,
        backdropUrl = null,
        logo = null,
        description = null,
        genres = emptyList(),
        releaseInfo = null,
        imdbRating = null,
        language = null,
        country = null,
        videos = videos,
        status = status
    )

    private fun episode(season: Int, episode: Int, released: String) = CwVideoSummary(
        id = "tt-test:$season:$episode",
        title = "Episode $episode",
        released = released,
        thumbnail = null,
        season = season,
        episode = episode,
        overview = null
    )
}
