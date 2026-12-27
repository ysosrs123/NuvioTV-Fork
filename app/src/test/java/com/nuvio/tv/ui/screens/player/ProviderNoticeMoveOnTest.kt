package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderNoticeMoveOnTest {
    @Test
    fun `a notice on a source auto play chose moves on`() {
        assertTrue(ProviderNoticeMoveOn.applies(chosenByArc = true, mediaServerPlayback = false))
    }

    @Test
    fun `an auto played next episode counts as chosen by Arc`() {
        val next = "https://c.example/s01e02.mkv"
        assertTrue(ProviderNoticeMoveOn.chosenByArc(0, next, autoSelectedUrlAfterEpisodeSwitch(true, next)))
    }

    @Test
    fun `a next episode the viewer picked keeps the card`() {
        val next = "https://c.example/s01e02.mkv"
        assertNull(autoSelectedUrlAfterEpisodeSwitch(false, next))
        assertFalse(ProviderNoticeMoveOn.chosenByArc(0, next, autoSelectedUrlAfterEpisodeSwitch(false, next)))
        assertNull(autoSelectedUrlAfterEpisodeSwitch(true, ""))
        assertNull(autoSelectedUrlAfterEpisodeSwitch(true, "torrent://abc"))
    }

    @Test
    fun `a notice on a source the viewer picked keeps the card`() {
        assertFalse(ProviderNoticeMoveOn.applies(chosenByArc = false, mediaServerPlayback = false))
    }

    @Test
    fun `a trailer of the listed size plays when the viewer picked it and moves on when Arc did`() {
        val url = "https://c.example/film-trailer.mkv"
        val size = 1_126_302_218L
        val byViewer = ProviderNoticeMoveOn.chosenByArc(0, url, null)
        assertTrue(playsChosenShortFile(byViewer, size, size))
        val byAutoPlay = ProviderNoticeMoveOn.chosenByArc(0, url, url)
        assertFalse(playsChosenShortFile(byAutoPlay, size, size))
        assertTrue(ProviderNoticeMoveOn.applies(byAutoPlay, mediaServerPlayback = false))
        val afterFailover = ProviderNoticeMoveOn.chosenByArc(1, url, null)
        assertFalse(playsChosenShortFile(afterFailover, size, size))
        assertTrue(ProviderNoticeMoveOn.applies(afterFailover, mediaServerPlayback = false))
    }

    @Test
    fun `a notice in place of the file the viewer picked is still stopped`() {
        assertFalse(playsChosenShortFile(chosenByArc = false, contentLengthBytes = 5_042_778L, listedBytes = 3_370_875_769L))
    }

    @Test
    fun `media server playback keeps its own fallback`() {
        assertFalse(ProviderNoticeMoveOn.applies(chosenByArc = true, mediaServerPlayback = true))
    }

    @Test
    fun `auto play's pick and every failover after it count as chosen by Arc`() {
        assertTrue(ProviderNoticeMoveOn.chosenByArc(0, "https://a.example/f.mkv", "https://a.example/f.mkv"))
        assertTrue(ProviderNoticeMoveOn.chosenByArc(1, "https://b.example/f.mkv", "https://a.example/f.mkv"))
        assertFalse(ProviderNoticeMoveOn.chosenByArc(0, "https://b.example/f.mkv", "https://a.example/f.mkv"))
        assertFalse(ProviderNoticeMoveOn.chosenByArc(0, "", null))
        assertFalse(ProviderNoticeMoveOn.chosenByArc(0, "https://b.example/f.mkv", null))
    }

    @Test
    fun `no carried position lets the next source load the saved progress`() {
        assertNull(SourceFailoverSelection.startPositionMs(automatic = true, carriedPositionMs = null))
        assertNull(SourceFailoverSelection.startPositionMs(automatic = true, carriedPositionMs = 0L))
    }
}
