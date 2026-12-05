package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.ui.screens.player.AudioSinkStuckDetector.Decision
import com.nuvio.tv.ui.screens.player.IecFallbackPcmStep.Action
import org.junit.Assert.assertEquals
import org.junit.Test

class IecFallbackPcmStepTest {

    private fun next(
        decision: Decision,
        waits: Int = 0,
        pcmTried: Boolean = false,
        tunneling: Boolean = false,
        movedMs: Long = 0L,
        playing: Boolean = true,
        sameStream: Boolean = true
    ) = IecFallbackPcmStep.next(sameStream, pcmTried, tunneling, movedMs, playing, decision, waits)

    @Test
    fun anotherSourceOrEpisodeInTheSamePlayerStops() {
        assertEquals(Action.STOP, next(Decision.FIRE, sameStream = false))
        assertEquals(Action.STOP, next(Decision.SKIP, sameStream = false, waits = 3))
        assertEquals(Action.STOP, next(Decision.FIRE, sameStream = false, movedMs = -3_000_000L))
    }

    @Test
    fun aSeekEitherWayStops() {
        assertEquals(Action.STOP, next(Decision.FIRE, movedMs = -60_000L))
        assertEquals(Action.STOP, next(Decision.FIRE, movedMs = -300L))
        assertEquals(Action.STOP, next(Decision.SKIP, waits = 2, movedMs = 120_000L))
        assertEquals(Action.DECODE, next(Decision.FIRE, movedMs = -100L))
    }

    @Test
    fun aClearGateDecodesAtOnce() {
        assertEquals(Action.DECODE, next(Decision.FIRE))
    }

    @Test
    fun aHeldStepWaitsAndTriesAgain() {
        assertEquals(Action.WAIT, next(Decision.SKIP))
        assertEquals(Action.WAIT, next(Decision.RESET))
        assertEquals(Action.DECODE, next(Decision.FIRE, waits = 3))
    }

    @Test
    fun aGateThatOnlyHoldsStillDecodesAfterTheWaits() {
        assertEquals(Action.WAIT, next(Decision.SKIP, waits = IecFallbackPcmStep.MAX_WAITS - 1))
        assertEquals(Action.DECODE, next(Decision.SKIP, waits = IecFallbackPcmStep.MAX_WAITS))
    }

    @Test
    fun noOutputAfterTheWaitsLeavesTheSoundAlone() {
        assertEquals(Action.STOP, next(Decision.RESET, waits = IecFallbackPcmStep.MAX_WAITS))
    }

    @Test
    fun aPausedFilmWaits() {
        assertEquals(Action.WAIT, next(Decision.FIRE, playing = false))
        assertEquals(Action.STOP, next(Decision.FIRE, playing = false, waits = IecFallbackPcmStep.MAX_WAITS))
    }

    @Test
    fun soundThatMovedPcmAlreadyTriedOrTunnellingStop() {
        assertEquals(Action.STOP, next(Decision.FIRE, movedMs = 500L))
        assertEquals(Action.STOP, next(Decision.FIRE, pcmTried = true))
        assertEquals(Action.STOP, next(Decision.FIRE, tunneling = true))
        assertEquals(Action.DECODE, next(Decision.FIRE, movedMs = 100L))
    }
}
