package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatArcFoundTest {
    private fun swarm(seconds: Int, seeds: Int, peers: Int, bytesPerSecond: Long, endMs: Long = 1_000_000L) =
        (0..seconds step 2).map { SwarmSample(endMs - seconds * 1_000L + it * 1_000L, seeds, peers, bytesPerSecond) }

    @Test
    fun noPeersOrNoBytesForTwentySecondsIsADeadTorrent() {
        val now = 1_000_000L
        val noPeers = TorrentSwarmCheck.dead(swarm(22, 0, 0, 0L), now, 0.0f, 0L)!!
        assertEquals(0, noPeers.peers)
        assertTrue(noPeers.coveredMs >= TorrentSwarmCheck.DEAD_COVERED_MS)
        val choked = TorrentSwarmCheck.dead(swarm(22, 3, 12, 0L), now, 0.0f, 0L)!!
        assertTrue(choked.nothingSent)
        assertEquals(12, choked.peers)
    }

    @Test
    fun aShortLookAnyDataOrAFullBufferIsNotDead() {
        val now = 1_000_000L
        assertNull(TorrentSwarmCheck.dead(swarm(10, 0, 0, 0L), now, 0.0f, 0L))
        assertNull(TorrentSwarmCheck.dead(swarm(22, 1, 3, 2_000L), now, 0.0f, 0L))
        assertNull(TorrentSwarmCheck.dead(swarm(22, 0, 0, 0L), now, 1f, 0L))
        assertNull(TorrentSwarmCheck.dead(swarm(22, 0, 0, 0L), now, 0.1f, 60_000L))
        val revived = swarm(22, 0, 0, 0L) + SwarmSample(now - 1_000L, 2, 5, 400_000L)
        assertNull(TorrentSwarmCheck.dead(revived, now, 0.0f, 0L))
    }

    /** Report 1055: 12 seeds, 0.2 MB/s, the film needs 1.06 MB/s. */
    @Test
    fun aHealthyLookingSwarmThatIsSimplySlow() {
        val now = 1_000_000L
        val filmRate = 2_730_000_000L * 8L / 2_570L
        val found = TorrentSwarmCheck.slow(swarm(32, 12, 40, 200_000L), now, filmRate, 0.05f, 3_000L)!!
        assertEquals(12, found.seeds)
        assertEquals(1_600_000L, found.bitsPerSecond)
        assertNull(TorrentSwarmCheck.thin(swarm(50, 12, 40, 200_000L), now, filmRate, 0.05f, 3_000L))
    }

    @Test
    fun aSwarmAboveHalfTheRateOrALookTooShortIsNotSlow() {
        val now = 1_000_000L
        val filmRate = 8_000_000L
        assertNull(TorrentSwarmCheck.slow(swarm(32, 12, 40, 600_000L), now, filmRate, 0.05f, 0L))
        assertNull(TorrentSwarmCheck.slow(swarm(20, 12, 40, 100_000L), now, filmRate, 0.05f, 0L))
        assertNull(TorrentSwarmCheck.slow(swarm(32, 12, 40, 100_000L), now, null, 0.05f, 0L))
        assertNull(TorrentSwarmCheck.slow(swarm(32, 12, 40, 100_000L), now, filmRate, 0.05f, 45_000L))
    }

    private val now = 1_000_000L

    /** A start that gave up: 0 seeds, 1 to 3 peers, about 140 KB a second for the whole minute. */
    private fun thinSwarm(): List<SwarmSample> = (0..30).map { i ->
        SwarmSample(atMs = now - 61_000L + i * 2_000L, seeds = 0, peers = 1 + i % 3, bytesPerSecond = 140_000L)
    }

    @Test
    fun thinSwarmWithNoSeedsIsFound() {
        val found = TorrentSwarmCheck.thin(thinSwarm(), now, filmBitsPerSecond = 4_000_000L, totalProgress = 0.01f, bufferedAheadMs = 0L)
        assertEquals(ThinSwarm(seeds = 0, peers = 3, bitsPerSecond = 1_120_000L), found)
        assertEquals("1.1 Mbit/s", PlayerErrorCauses.rateText(found!!.bitsPerSecond))
    }

    @Test
    fun healthySwarmIsNotFound() {
        val samples = (0..30).map { SwarmSample(now - 60_000L + it * 2_000L, seeds = 24, peers = 30, bytesPerSecond = 322_000L) }
        assertNull(TorrentSwarmCheck.thin(samples, now, 2_500_000L, totalProgress = 0.2f, bufferedAheadMs = 5_000L))
    }

    @Test
    fun thinSwarmNeedsTheWholeMinuteAndASlowRate() {
        val shortLook = thinSwarm().filter { it.atMs >= now - 20_000L }
        assertNull(TorrentSwarmCheck.thin(shortLook, now, 4_000_000L, 0.01f, 0L))
        val fast = thinSwarm().map { it.copy(seeds = 2, bytesPerSecond = 3_000_000L) }
        assertNull(TorrentSwarmCheck.thin(fast, now, 4_000_000L, 0.01f, 0L))
        val threeSeeds = thinSwarm().map { it.copy(seeds = 3) }
        assertNull(TorrentSwarmCheck.thin(threeSeeds, now, 4_000_000L, 0.01f, 0L))
    }

    @Test
    fun thinSwarmSaysNothingWhenThePlayerIsFine() {
        assertNull(TorrentSwarmCheck.thin(thinSwarm(), now, null, 0.01f, 0L))
        assertNull(TorrentSwarmCheck.thin(thinSwarm(), now, 4_000_000L, totalProgress = 1f, bufferedAheadMs = 0L))
        assertNull(TorrentSwarmCheck.thin(thinSwarm(), now, 4_000_000L, 0.01f, bufferedAheadMs = 90_000L))
    }

    @Test
    fun aReadingThatNeverChangedStillCoversTheMinute() {
        val one = listOf(SwarmSample(now - 70_000L, seeds = 1, peers = 2, bytesPerSecond = 50_000L))
        assertEquals(ThinSwarm(1, 2, 400_000L), TorrentSwarmCheck.thin(one, now, 4_000_000L, 0.05f, 2_000L))
    }

    @Test
    fun windowKeepsTheReadingInForceAndStartsAgainForANewTorrent() {
        val window = SwarmWindow()
        window.add("a", SwarmSample(0L, 0, 1, 10L))
        window.add("a", SwarmSample(30_000L, 0, 1, 10L))
        window.add("a", SwarmSample(95_000L, 0, 1, 10L))
        assertEquals(listOf(30_000L, 95_000L), window.recent().map { it.atMs })
        window.add("b", SwarmSample(96_000L, 5, 9, 10L))
        assertEquals(listOf(96_000L), window.recent().map { it.atMs })
    }

    @Test
    fun filmRateComesFromSizeAndLength() {
        assertEquals(4_000_000L, TorrentSwarmCheck.filmBitsPerSecond(3_000_000_000L, 6_000_000L, null))
        assertEquals(3_076_923L, TorrentSwarmCheck.filmBitsPerSecond(3_000_000_000L, null, 130))
        assertNull(TorrentSwarmCheck.filmBitsPerSecond(null, 6_000_000L, 130))
    }

    /** A 1080p screen that lists only 50 Hz, with a 23.976 fps episode. */
    @Test
    fun screenWithOnly50HzIsFound() {
        val found = ScreenRateCheck.find(23.976025f, 1920, 1080, 49.999f, listOf(50f), emptyList(), resolutionMatching = false, resolutionSwitching = true)
        assertNotNull(found)
        assertEquals(Judder.Twice, found!!.judder)
        assertEquals(listOf(24, 48), found.suggested)
        assertEquals(listOf(50f), found.ratesHere)
        assertFalse(found.resolutionMatchingHelps)
        assertEquals("23.976", ScreenRateCheck.rateText(found.filmFps))
    }

    /** A 4K screen that lists every film rate. */
    @Test
    fun screenWithTheFilmsRateIsNotFound() {
        val am9 = listOf(23.976f, 24f, 25f, 29.97f, 30f, 50f, 59.94f, 60f)
        assertNull(ScreenRateCheck.find(23.976025f, 3840, 2160, 23.976025f, am9, emptyList(), false, true))
        assertNull(ScreenRateCheck.find(23.976025f, 3840, 2160, 59.94006f, am9, emptyList(), false, true))
        assertNull(ScreenRateCheck.find(25f, 3840, 2160, 50f, listOf(50f), emptyList(), false, true))
    }

    @Test
    fun resolutionMatchingHelpsOnlyWhenOffSwitchableAndAnotherSizeHasTheRate() {
        val other = listOf(23.976f, 50f, 60f)
        assertTrue(ScreenRateCheck.find(23.976f, 1920, 1080, 50f, listOf(50f), other, false, true)!!.resolutionMatchingHelps)
        assertFalse(ScreenRateCheck.find(23.976f, 1920, 1080, 50f, listOf(50f), other, true, true)!!.resolutionMatchingHelps)
        assertFalse(ScreenRateCheck.find(23.976f, 1920, 1080, 50f, listOf(50f), listOf(50f, 60f), false, true)!!.resolutionMatchingHelps)
        assertFalse(ScreenRateCheck.find(23.976f, 1920, 1080, 50f, listOf(50f), other, false, resolutionSwitching = false)!!.resolutionMatchingHelps)
    }

    @Test
    fun suggestionsLeaveOutRatesTheScreenAlreadyOffers() {
        val sixty = ScreenRateCheck.find(23.976f, 1920, 1080, 60f, listOf(60f), emptyList(), false, true)!!
        assertEquals(listOf(24, 48), sixty.suggested)
        assertEquals(Judder.Often, sixty.judder)
        assertEquals(listOf(25, 50), ScreenRateCheck.find(25f, 1920, 1080, 60f, listOf(60f), emptyList(), false, true)!!.suggested)
        assertEquals(listOf(30, 60), ScreenRateCheck.suggestions(29.97f, listOf(50f)))
        assertEquals(listOf(50), ScreenRateCheck.suggestions(50f, emptyList()))
        assertFalse(60 in ScreenRateCheck.suggestions(23.976f, emptyList()))
    }

    @Test
    fun missingFactsFindNothing() {
        assertNull(ScreenRateCheck.find(null, 1920, 1080, 50f, listOf(50f), emptyList(), false, true))
        assertNull(ScreenRateCheck.find(23.976f, 1920, 1080, null, listOf(50f), emptyList(), false, true))
        assertNull(ScreenRateCheck.find(23.976f, 1920, 1080, 50f, emptyList(), emptyList(), false, true))
    }

    @Test
    fun ratesThatSuitAFilm() {
        assertTrue(ScreenRateCheck.suits(24f, 23.976f))
        assertTrue(ScreenRateCheck.suits(47.952f, 23.976f))
        assertTrue(ScreenRateCheck.suits(120f, 24f))
        assertFalse(ScreenRateCheck.suits(24f, 25f))
        assertFalse(ScreenRateCheck.suits(60f, 23.976f))
        assertEquals(Judder.Once, ScreenRateCheck.judder(49f, 24f))
    }

    @Test
    fun rateTextIsShort() {
        assertEquals("50", ScreenRateCheck.rateText(50f))
        assertEquals("59.94", ScreenRateCheck.rateText(59.94006f))
        assertEquals("29.97", ScreenRateCheck.rateText(29.97003f))
    }

    @Test
    fun checkRowFollowsTheCause() {
        fun card(cause: PlayerErrorCause, help: Boolean = false) = PlayerErrorCard(cause, "t", "m", null, videoSettingsHelp = help)
        assertEquals(WhatArcFoundRow.VideoSettings, checkRowFor(card(PlayerErrorCause.ScreenRate, help = true)))
        assertNull(checkRowFor(card(PlayerErrorCause.ScreenRate, help = false)))
        assertEquals(WhatArcFoundRow.TrySource, checkRowFor(card(PlayerErrorCause.TorrentFewSeeds)))
        assertEquals(WhatArcFoundRow.TrySource, checkRowFor(card(PlayerErrorCause.ServerSilent)))
        assertEquals(WhatArcFoundRow.TrySourceNotice, checkRowFor(card(PlayerErrorCause.ProviderNotice)))
        assertEquals("torrent_few_seeds", PlayerErrorCause.TorrentFewSeeds.key)
        assertEquals("no_suitable_rate", PlayerErrorCause.ScreenRate.key)
    }
}
