package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.local.NextEpisodeThresholdMode
import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.data.repository.SkipInterval
import com.nuvio.tv.domain.model.Video
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerNextEpisodeRulesTest {

    private fun ep(season: Int?, episode: Int?, id: String = "s${season}e${episode}") =
        Video(
            id = id,
            title = id,
            released = null,
            thumbnail = null,
            season = season,
            episode = episode,
            overview = null
        )

    @Test
    fun `next episode waits for the last of several outros`() {
        val outros = listOf(
            SkipInterval(2400.0, 2460.0, "outro", "server"),
            SkipInterval(2600.0, 2640.0, "outro", "server")
        )
        fun showsAt(seconds: Long) = PlayerNextEpisodeRules.shouldShowNextEpisodeCard(
            positionMs = seconds * 1_000L,
            durationMs = 2_640_000L,
            skipIntervals = outros,
            thresholdMode = NextEpisodeThresholdMode.PERCENTAGE,
            thresholdPercent = 99f,
            thresholdMinutesBeforeEnd = 1f
        )
        assertFalse(showsAt(2420))
        assertTrue(showsAt(2600))
    }

    @Test
    fun `advances to next episode in same season`() {
        val videos = listOf(ep(1, 1), ep(1, 2), ep(1, 3))
        val next = PlayerNextEpisodeRules.resolveNextEpisode(videos, currentSeason = 1, currentEpisode = 2)
        assertEquals("s1e3", next?.id)
    }

    @Test
    fun `crosses into next season after the season finale`() {
        val videos = listOf(ep(1, 1), ep(1, 2), ep(2, 1))
        val next = PlayerNextEpisodeRules.resolveNextEpisode(videos, currentSeason = 1, currentEpisode = 2)
        assertEquals("s2e1", next?.id)
    }

    @Test
    fun `skips an episode the media server has no file for`() {
        val missing = ep(1, 2, ServerItemRef("jf1", "e2").encode()).copy(available = false)
        val videos = listOf(ep(1, 1, ServerItemRef("jf1", "e1").encode()), missing, ep(1, 3, ServerItemRef("jf1", "e3").encode()))
        val next = PlayerNextEpisodeRules.resolveNextEpisode(videos, currentSeason = 1, currentEpisode = 1)
        assertEquals(ServerItemRef("jf1", "e3").encode(), next?.id)
        assertNull(PlayerNextEpisodeRules.resolveNextEpisode(videos.take(2), currentSeason = 1, currentEpisode = 1))
    }

    @Test
    fun `keeps an addon episode flagged unavailable as the next episode`() {
        val videos = listOf(ep(1, 1), ep(1, 2).copy(available = false), ep(1, 3))
        val next = PlayerNextEpisodeRules.resolveNextEpisode(videos, currentSeason = 1, currentEpisode = 1)
        assertEquals("s1e2", next?.id)
    }

    @Test
    fun `returns null after the very last episode`() {
        val videos = listOf(ep(1, 1), ep(1, 2))
        val next = PlayerNextEpisodeRules.resolveNextEpisode(videos, currentSeason = 1, currentEpisode = 2)
        assertNull(next)
    }

    @Test
    fun `returns null when the current episode is not in the list`() {
        val videos = listOf(ep(1, 1), ep(1, 2))
        val next = PlayerNextEpisodeRules.resolveNextEpisode(videos, currentSeason = 3, currentEpisode = 9)
        assertNull(next)
    }

    @Test
    fun `absolute numbering advances by episode when the caller has no season`() {
        // Season-less anime: the caller has no season but the meta videos still carry one.
        val videos = listOf(ep(1, 5), ep(1, 6), ep(1, 7))
        val next = PlayerNextEpisodeRules.resolveNextEpisode(videos, currentSeason = null, currentEpisode = 6)
        assertEquals("s1e7", next?.id)
    }

    @Test
    fun `absolute numbering advances when the meta videos also lack a season`() {
        val videos = listOf(ep(null, 5, "e5"), ep(null, 6, "e6"), ep(null, 7, "e7"))
        val next = PlayerNextEpisodeRules.resolveNextEpisode(videos, currentSeason = null, currentEpisode = 6)
        assertEquals("e7", next?.id)
    }

    @Test
    fun `absolute numbering returns null after the last episode`() {
        val videos = listOf(ep(null, 5, "e5"), ep(null, 6, "e6"))
        val next = PlayerNextEpisodeRules.resolveNextEpisode(videos, currentSeason = null, currentEpisode = 6)
        assertNull(next)
    }

    @Test
    fun `timestamped episode does not air early on its local release day`() {
        val eastern = ZoneId.of("America/Detroit")
        val before = Clock.fixed(Instant.parse("2026-07-15T14:59:59Z"), eastern)
        val exact = Clock.fixed(Instant.parse("2026-07-15T15:00:00Z"), eastern)

        assertFalse(PlayerNextEpisodeRules.hasEpisodeAired("2026-07-15T15:00:00Z", before))
        assertTrue(PlayerNextEpisodeRules.hasEpisodeAired("2026-07-15T15:00:00Z", exact))
    }

    private fun shouldShow(
        positionMs: Long,
        durationMs: Long,
        skipIntervals: List<SkipInterval> = emptyList(),
        mode: NextEpisodeThresholdMode = NextEpisodeThresholdMode.PERCENTAGE,
        percent: Float = 97f,
        minutesBeforeEnd: Float = 2f
    ) = PlayerNextEpisodeRules.shouldShowNextEpisodeCard(
        positionMs = positionMs,
        durationMs = durationMs,
        skipIntervals = skipIntervals,
        thresholdMode = mode,
        thresholdPercent = percent,
        thresholdMinutesBeforeEnd = minutesBeforeEnd
    )

    private fun outro(startSec: Double, endSec: Double) =
        SkipInterval(startTime = startSec, endTime = endSec, type = "outro", provider = "introdb")

    @Test
    fun `percentage mode fires past the threshold`() {
        assertTrue(shouldShow(positionMs = 44 * 60_000L, durationMs = 45 * 60_000L))
    }

    @Test
    fun `a duration below the position does not fire in percentage mode`() {
        // 25 minutes into a 45 minute episode, player transiently reports 20 minutes.
        assertFalse(shouldShow(positionMs = 25 * 60_000L, durationMs = 20 * 60_000L))
    }

    @Test
    fun `a duration below the position does not fire in minutes mode`() {
        assertFalse(
            shouldShow(
                positionMs = 25 * 60_000L,
                durationMs = 20 * 60_000L,
                mode = NextEpisodeThresholdMode.MINUTES_BEFORE_END
            )
        )
    }

    @Test
    fun `a duration below the position does not fire with outro segments`() {
        assertFalse(
            shouldShow(
                positionMs = 25 * 60_000L,
                durationMs = 20 * 60_000L,
                skipIntervals = listOf(outro(startSec = 1_180.0, endSec = 1_200.0))
            )
        )
    }

    @Test
    fun `the end of the episode still fires within the epsilon`() {
        val durationMs = 45 * 60_000L
        assertTrue(shouldShow(positionMs = durationMs, durationMs = durationMs))
        assertTrue(shouldShow(positionMs = durationMs + 500L, durationMs = durationMs))
    }

    @Test
    fun `position beyond the epsilon does not fire`() {
        val durationMs = 45 * 60_000L
        assertFalse(shouldShow(positionMs = durationMs + 1_001L, durationMs = durationMs))
    }

    @Test
    fun `minutes mode fires inside the window`() {
        assertTrue(
            shouldShow(
                positionMs = 44 * 60_000L,
                durationMs = 45 * 60_000L,
                mode = NextEpisodeThresholdMode.MINUTES_BEFORE_END
            )
        )
    }

    @Test
    fun `a short gap after the outro still shows the card at the user's threshold`() {
        val durationMs = 45 * 60_000L
        val outro = listOf(SkipInterval(2580.0, 2680.0, "outro", "server"))
        fun showsAt(positionMs: Long) = PlayerNextEpisodeRules.shouldShowNextEpisodeCard(
            positionMs = positionMs,
            durationMs = durationMs,
            skipIntervals = outro,
            thresholdMode = NextEpisodeThresholdMode.MINUTES_BEFORE_END,
            thresholdPercent = 99f,
            thresholdMinutesBeforeEnd = 2f
        )
        assertFalse(showsAt(durationMs - 150_000L))
        assertTrue(showsAt(durationMs - 110_000L))
    }

    @Test
    fun `an explicit post-credits scene still holds the card until it ends`() {
        val durationMs = 45 * 60_000L
        val intervals = listOf(
            SkipInterval(2500.0, 2600.0, "outro", "introdb"),
            SkipInterval(2600.0, 2680.0, "post-credits", "introdb")
        )
        fun showsAt(positionMs: Long) = PlayerNextEpisodeRules.shouldShowNextEpisodeCard(
            positionMs = positionMs,
            durationMs = durationMs,
            skipIntervals = intervals,
            thresholdMode = NextEpisodeThresholdMode.MINUTES_BEFORE_END,
            thresholdPercent = 99f,
            thresholdMinutesBeforeEnd = 2f
        )
        assertFalse(showsAt(2_650_000L))
        assertTrue(showsAt(2_680_000L))
    }

    @Test
    fun `an unknown duration never fires`() {
        assertFalse(shouldShow(positionMs = 25 * 60_000L, durationMs = 0L))
    }

    // IntroDB timestamps from a longer release can start after a shorter file ends
    // (25 fps cut, 4% shorter): outro at 2506-2531 s, file of 2428 s.
    private val outroAfterFileEnd = listOf(outro(startSec = 2_506.0, endSec = 2_531.0))

    private fun shouldShowWithOutro(
        positionMs: Long,
        durationMs: Long,
        mode: NextEpisodeThresholdMode = NextEpisodeThresholdMode.MINUTES_BEFORE_END,
        percent: Float = 99f
    ) = shouldShow(
        positionMs = positionMs,
        durationMs = durationMs,
        skipIntervals = outroAfterFileEnd,
        mode = mode,
        percent = percent,
        minutesBeforeEnd = 1f
    )

    @Test
    fun `an outro starting after the end of the file falls back to the percentage threshold`() {
        val mode = NextEpisodeThresholdMode.PERCENTAGE
        // 99% of 2428 s is 2403.72 s.
        assertFalse(shouldShowWithOutro(positionMs = 2_403_000L, durationMs = 2_428_000L, mode = mode))
        assertTrue(shouldShowWithOutro(positionMs = 2_404_000L, durationMs = 2_428_000L, mode = mode))
    }

    @Test
    fun `an outro starting after the end of the file falls back to the minutes threshold`() {
        assertFalse(shouldShowWithOutro(positionMs = 2_367_000L, durationMs = 2_428_000L))
        assertTrue(shouldShowWithOutro(positionMs = 2_368_000L, durationMs = 2_428_000L))
    }

    @Test
    fun `an outro ending near the file end still fires at the outro start`() {
        assertFalse(shouldShowWithOutro(positionMs = 2_505_000L, durationMs = 2_533_000L))
        assertTrue(shouldShowWithOutro(positionMs = 2_506_000L, durationMs = 2_533_000L))
    }

    // Smallville S3E13: outro at 2524-2563 s, file of 2574 s. The 11 s tail is shorter than
    // the threshold window in both modes (99% leaves 25.74 s, 1 minute leaves 60 s).
    private val shortTailOutro = outro(startSec = 2_524.0, endSec = 2_563.0)

    private fun cardAt(
        positionMs: Long,
        mode: NextEpisodeThresholdMode,
        skipIntervals: List<SkipInterval> = listOf(shortTailOutro)
    ) = shouldShow(
        positionMs = positionMs,
        durationMs = 2_574_000L,
        skipIntervals = skipIntervals,
        mode = mode,
        percent = 99f,
        minutesBeforeEnd = 1f
    )

    @Test
    fun `a short heuristic tail after an outro shows the card at the user's threshold`() {
        // One minute before the end of a 2550 s file is 2490 s.
        assertFalse(shouldShowWithOutro(positionMs = 2_489_000L, durationMs = 2_550_000L))
        assertTrue(shouldShowWithOutro(positionMs = 2_540_000L, durationMs = 2_550_000L))
    }

    @Test
    fun `a short heuristic tail shows the card at the threshold once the credits run`() {
        val percentage = NextEpisodeThresholdMode.PERCENTAGE
        assertFalse(cardAt(positionMs = 2_547_000L, mode = percentage))
        assertTrue(cardAt(positionMs = 2_549_000L, mode = percentage))
        assertTrue(cardAt(positionMs = 2_574_000L, mode = percentage))
        // One minute before the end is 2514 s, ten seconds before the credits start.
        val minutes = NextEpisodeThresholdMode.MINUTES_BEFORE_END
        assertFalse(cardAt(positionMs = 2_523_999L, mode = minutes))
        assertTrue(cardAt(positionMs = 2_524_000L, mode = minutes))
        assertTrue(cardAt(positionMs = 2_574_000L, mode = minutes))
    }

    @Test
    fun `a short heuristic tail follows the latest outro`() {
        val intervals = listOf(outro(startSec = 2_500.0, endSec = 2_520.0), shortTailOutro)
        val mode = NextEpisodeThresholdMode.MINUTES_BEFORE_END
        assertFalse(cardAt(2_523_999L, mode, intervals))
        assertTrue(cardAt(2_524_000L, mode, intervals))
    }

    @Test
    fun `a long heuristic tail shows the card at the threshold`() {
        // Outro ends 154 s before the end, outside a 1 minute window.
        val intervals = listOf(outro(startSec = 2_400.0, endSec = 2_420.0))
        val mode = NextEpisodeThresholdMode.MINUTES_BEFORE_END
        assertFalse(cardAt(2_513_999L, mode, intervals))
        assertTrue(cardAt(2_514_000L, mode, intervals))
    }

    @Test
    fun `an explicit post-credits scene still holds the card until the scene ends`() {
        val scene = SkipInterval(
            startTime = 2_563.0, endTime = 2_571.0, type = "post-credits", provider = "introdb"
        )
        for (mode in NextEpisodeThresholdMode.entries) {
            assertFalse(cardAt(2_570_999L, mode, listOf(shortTailOutro, scene)))
            assertTrue(cardAt(2_571_000L, mode, listOf(shortTailOutro, scene)))
        }
    }

    private fun awayFromEnd(positionMs: Long, durationMs: Long) =
        PlayerNextEpisodeRules.isAwayFromEnd(
            positionMs = positionMs,
            durationMs = durationMs,
            skipIntervals = emptyList(),
            thresholdMode = NextEpisodeThresholdMode.PERCENTAGE,
            thresholdPercent = 97f,
            thresholdMinutesBeforeEnd = 2f
        )

    @Test
    fun `the start of a stream is away from the end`() {
        assertTrue(awayFromEnd(positionMs = 0L, durationMs = 22 * 60_000L))
    }

    @Test
    fun `mid-episode is away from the end`() {
        assertTrue(awayFromEnd(positionMs = 11 * 60_000L, durationMs = 22 * 60_000L))
    }

    @Test
    fun `the previous file's end position is not away from the end`() {
        // Stale reading after a switch: previous episode's end against a similar duration.
        assertFalse(awayFromEnd(positionMs = 22 * 60_000L, durationMs = 22 * 60_000L))
    }

    @Test
    fun `a stale position inside the card threshold is not away from the end`() {
        // Previous episode ended at 22:00; the new one reports 22:20. Before the file end, but
        // past 97%, so it must not arm.
        assertFalse(awayFromEnd(positionMs = 22 * 60_000L, durationMs = 22 * 60_000L + 20_000L))
    }

    @Test
    fun `a resume inside the card window but below completion is not away from the end`() {
        // 17:30 of a 20 minute episode is 87.5%, so it resumes, but it is inside a 3 minute window.
        assertFalse(
            PlayerNextEpisodeRules.isAwayFromEnd(
                positionMs = 17 * 60_000L + 30_000L,
                durationMs = 20 * 60_000L,
                skipIntervals = emptyList(),
                thresholdMode = NextEpisodeThresholdMode.MINUTES_BEFORE_END,
                thresholdPercent = 97f,
                thresholdMinutesBeforeEnd = 3f
            )
        )
    }

    @Test
    fun `an unknown duration is not away from the end`() {
        assertFalse(awayFromEnd(positionMs = 0L, durationMs = 0L))
    }

    private fun mixStep(inWindow: Boolean = true, counting: Boolean = true, previous: Long = 100_000L, now: Long) =
        PlayerNextEpisodeRules.mixCardStep(inWindow, counting, previous, now)

    @Test
    fun `a mix card keeps counting while playback moves forward or jitters`() {
        assertEquals(PlayerNextEpisodeRules.MixCardStep.KEEP, mixStep(now = 100_500L))
        assertEquals(PlayerNextEpisodeRules.MixCardStep.KEEP, mixStep(now = 99_000L))
    }

    @Test
    fun `rewinding inside the window stops the mix count but keeps the card`() {
        assertEquals(PlayerNextEpisodeRules.MixCardStep.STOP_COUNTING, mixStep(now = 90_000L))
    }

    @Test
    fun `a card with no count stays when rewinding inside the window`() {
        assertEquals(PlayerNextEpisodeRules.MixCardStep.KEEP, mixStep(counting = false, now = 90_000L))
    }

    @Test
    fun `leaving the window hides the mix card`() {
        assertEquals(PlayerNextEpisodeRules.MixCardStep.HIDE, mixStep(inWindow = false, now = 10_000L))
        assertEquals(PlayerNextEpisodeRules.MixCardStep.HIDE, mixStep(inWindow = false, counting = false, now = 10_000L))
    }

    @Test
    fun `the mix countdown takes eight seconds of playing time`() = runTest {
        val shown = mutableListOf<Int>()
        PlayerNextEpisodeRules.countMixDown(8, running = { true }, onSecond = shown::add)
        assertEquals((8 downTo 1).toList(), shown)
        assertEquals(8_000L, testScheduler.currentTime)
    }

    @Test
    fun `a pause holds the mix countdown until play resumes`() = runTest {
        var playing = true
        val shown = mutableListOf<Int>()
        val job = launch { PlayerNextEpisodeRules.countMixDown(2, running = { playing }, onSecond = shown::add) }
        advanceTimeBy(1_100L)
        playing = false
        advanceTimeBy(60_000L)
        assertEquals(listOf(2, 1), shown)
        assertTrue(job.isActive)
        playing = true
        advanceTimeBy(1_100L)
        assertFalse(job.isActive)
    }

    @Test
    fun `post-credits skip starts at the outro followed by an explicit scene`() {
        val intervals = listOf(
            outro(startSec = 2_400.0, endSec = 2_520.0),
            SkipInterval(startTime = 2_525.0, endTime = 2_580.0, type = "post-credits", provider = "introdb")
        )
        assertEquals(2_400_000L, PlayerNextEpisodeRules.postCreditsSkipStartMs(intervals, 2_600_000L))
    }

    @Test
    fun `post-credits skip starts at the outro followed by a long tail`() {
        val intervals = listOf(outro(startSec = 2_400.0, endSec = 2_520.0))
        assertEquals(2_400_000L, PlayerNextEpisodeRules.postCreditsSkipStartMs(intervals, 2_600_000L))
    }

    @Test
    fun `no post-credits skip when the outro ends at the file end`() {
        val intervals = listOf(outro(startSec = 2_400.0, endSec = 2_598.0))
        assertNull(PlayerNextEpisodeRules.postCreditsSkipStartMs(intervals, 2_600_000L))
    }

    @Test
    fun `no post-credits skip without credits intervals`() {
        val intervals = listOf(
            SkipInterval(startTime = 60.0, endTime = 150.0, type = "intro", provider = "introdb")
        )
        assertNull(PlayerNextEpisodeRules.postCreditsSkipStartMs(intervals, 2_600_000L))
    }
}
