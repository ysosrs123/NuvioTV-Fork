package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PausedLinkRefreshTest {
    private val minute = 60_000L
    private val plainLink = "https://example.com/video.mkv"

    private fun pausedFor(minutes: Long, answerAfterResume: Boolean = false): RefusalEvidence {
        val watch = RefusalWatch()
        watch.onAnswer(206, hadRange = true, nowMs = 0L)
        watch.onPlayWhenReady(false, nowMs = minute)
        watch.onPlayWhenReady(true, nowMs = minute + minutes * minute)
        if (answerAfterResume) watch.onAnswer(206, hadRange = true, nowMs = 2 * minute + minutes * minute)
        return watch.evidence(nowMs = 3 * minute + minutes * minute)
    }

    @Test fun `a refusal after a long pause asks the source for a fresh link`() {
        val evidence = pausedFor(274)
        listOf(400, 401, 403, 410).forEach {
            assertTrue("$it", pausedLinkRefreshApplies(it, evidence, firstPictureShown = true))
        }
    }

    @Test fun `other answers after a long pause are left to the usual recovery`() {
        val evidence = pausedFor(274)
        listOf(404, 416, 426, 428, 429, 500, 503).forEach {
            assertFalse("$it", pausedLinkRefreshApplies(it, evidence, firstPictureShown = true))
        }
        assertFalse(pausedLinkRefreshApplies(null, evidence, firstPictureShown = true))
    }

    @Test fun `a short pause or a link that answered since is no proof`() {
        assertFalse(pausedLinkRefreshApplies(400, pausedFor(20), firstPictureShown = true))
        assertFalse(pausedLinkRefreshApplies(400, pausedFor(274, answerAfterResume = true), firstPictureShown = true))
        assertFalse(pausedLinkRefreshApplies(403, RefusalEvidence.NONE, firstPictureShown = true))
    }

    @Test fun `before the first picture the start-up paths keep the refusal`() {
        assertFalse(pausedLinkRefreshApplies(400, pausedFor(274), firstPictureShown = false))
    }

    @Test fun `media server, live and torrent streams are left out`() {
        val evidence = pausedFor(274)
        val server = evidence.forStream(ownAddress = false, serverOrLive = true)
        val own = evidence.forStream(ownAddress = true, serverOrLive = false)
        assertFalse(pausedLinkRefreshApplies(400, server, firstPictureShown = true))
        assertFalse(pausedLinkRefreshApplies(403, own, firstPictureShown = true))
        assertFalse(expiredLinkRefreshApplies("torrent://abc", null, null, linkError = true, refusedAfterPlaying = true))
    }

    @Test fun `a link that had been sending the film and is refused while playing is asked for again`() {
        // Inbox 651: TorBox through AIOStreams answered 206 for 135 minutes, then 400 to every request.
        val watch = RefusalWatch()
        watch.onAnswer(206, hadRange = true, nowMs = 0L)
        watch.onAnswer(206, hadRange = true, nowMs = 135 * minute)
        val evidence = watch.evidence(nowMs = 135 * minute + 1_000L)
        listOf(400, 401, 403, 410).forEach {
            assertTrue("$it", playingLinkRefreshApplies(it, evidence, firstPictureShown = true))
            assertFalse("$it", pausedLinkRefreshApplies(it, evidence, firstPictureShown = true))
        }
        listOf(404, 416, 429, 500, 503).forEach {
            assertFalse("$it", playingLinkRefreshApplies(it, evidence, firstPictureShown = true))
        }
        assertFalse(playingLinkRefreshApplies(null, evidence, firstPictureShown = true))
        assertFalse(playingLinkRefreshApplies(400, evidence, firstPictureShown = false))
    }

    @Test fun `a link refused before it sent anything, a media server, live or the torrent engine are left out`() {
        assertFalse(playingLinkRefreshApplies(400, RefusalWatch().evidence(nowMs = 0L), firstPictureShown = true))
        val watch = RefusalWatch()
        watch.onAnswer(206, hadRange = true, nowMs = 0L)
        val evidence = watch.evidence(nowMs = minute)
        assertFalse(playingLinkRefreshApplies(403, evidence.forStream(ownAddress = false, serverOrLive = true), true))
        assertFalse(playingLinkRefreshApplies(403, evidence.forStream(ownAddress = true, serverOrLive = false), true))
    }

    @Test fun `a plain link is fetched again once when it ran out in a pause`() {
        assertFalse(expiredLinkRefreshApplies(plainLink, null, null, linkError = true))
        assertTrue(expiredLinkRefreshApplies(plainLink, null, null, linkError = true, refusedAfterPlaying = true))
        assertFalse(expiredLinkRefreshApplies(plainLink, null, plainLink, linkError = true, refusedAfterPlaying = true))
        assertFalse(expiredLinkRefreshApplies(plainLink, null, null, linkError = false, refusedAfterPlaying = true))
    }
}
