package com.nuvio.tv.ui.screens.player

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerAudioUnderrunCounterTest {

    @After
    fun tearDown() = PlayerAudioUnderrunCounter.reset()

    @Test
    fun theOutputTrackCountIsKeptApartFromThePlayersOwn() {
        PlayerAudioUnderrunCounter.reset()
        PlayerAudioUnderrunCounter.record()
        PlayerAudioUnderrunCounter.noteOutputTrack(640)
        assertEquals(1, PlayerAudioUnderrunCounter.current())
        assertEquals(640, PlayerAudioUnderrunCounter.outputTrack())
    }

    @Test
    fun aTrackNotReadYetLeavesTheLastCountAlone() {
        PlayerAudioUnderrunCounter.reset()
        PlayerAudioUnderrunCounter.noteOutputTrack(-1)
        assertNull(PlayerAudioUnderrunCounter.outputTrack())
        PlayerAudioUnderrunCounter.noteOutputTrack(7)
        PlayerAudioUnderrunCounter.noteOutputTrack(-1)
        assertEquals(7, PlayerAudioUnderrunCounter.outputTrack())
    }

    @Test
    fun aRebuiltTrackNotReadYetKeepsTheCountSoFar() {
        PlayerAudioUnderrunCounter.reset()
        PlayerAudioUnderrunCounter.noteOutputTrack(640)
        PlayerAudioUnderrunCounter.noteOutputTrack(-1)
        assertEquals(640, PlayerAudioUnderrunCounter.outputTrack())
    }

    @Test
    fun aNewFilmForgetsTheOutputTrackCount() {
        PlayerAudioUnderrunCounter.noteOutputTrack(12)
        PlayerAudioUnderrunCounter.reset()
        assertNull(PlayerAudioUnderrunCounter.outputTrack())
        assertEquals(0, PlayerAudioUnderrunCounter.current())
    }

    @Test
    fun `a direct track keeps its last count until the next film`() {
        PlayerAudioUnderrunCounter.noteDirectTrack(0)
        PlayerAudioUnderrunCounter.noteDirectTrack(null)
        assertEquals(0, PlayerAudioUnderrunCounter.directTrack())
        PlayerAudioUnderrunCounter.reset()
        assertNull(PlayerAudioUnderrunCounter.directTrack())
    }
}
