package com.nuvio.tv.ui.screens.player

import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.data.repository.AddonEventDispatcher
import com.nuvio.tv.data.repository.AddonPlayerAction
import com.nuvio.tv.data.repository.AddonPlayerEventTarget
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerPlayPauseTest {
    @Test
    fun `play pause clears ExoPlayer play intent while rebuffering`() {
        val controller = controllerWithExoPlayer(playWhenReady = true)
        every { controller.hasRenderedFirstFrame } returns true

        controller.onEvent(PlayerEvent.OnPlayPause, showPlaybackControls = false)

        assertFalse(requireNotNull(controller._exoPlayer).playWhenReady)
        verify { controller.userPausedManually = true }
    }

    @Test
    fun `play pause restores ExoPlayer play intent when paused while buffering`() {
        val controller = controllerWithExoPlayer(playWhenReady = false)

        controller.onEvent(PlayerEvent.OnPlayPause, showPlaybackControls = false)

        assertTrue(requireNotNull(controller._exoPlayer).playWhenReady)
    }

    @Test
    fun `play pause keeps the first load going`() {
        val controller = controllerWithExoPlayer(playWhenReady = true)

        controller.onEvent(PlayerEvent.OnPlayPause, showPlaybackControls = false)

        assertTrue(requireNotNull(controller._exoPlayer).playWhenReady)
        verify(exactly = 0) { controller.userPausedManually = true }
    }

    @Test
    fun `dedicated pause stops the first load`() {
        val controller = controllerWithExoPlayer(playWhenReady = true)

        controller.onEvent(PlayerEvent.OnSetPlaybackPaused(paused = true), showPlaybackControls = false)

        assertFalse(requireNotNull(controller._exoPlayer).playWhenReady)
        verify { controller.userPausedManually = true }
    }

    @Test
    fun `dedicated play preserves active ExoPlayer play intent during a rebuffer`() {
        val controller = controllerWithExoPlayer(playWhenReady = true)

        controller.onEvent(PlayerEvent.OnSetPlaybackPaused(paused = false), showPlaybackControls = false)

        assertTrue(requireNotNull(controller._exoPlayer).playWhenReady)
        verify(exactly = 0) { controller.userPausedManually = true }
    }

    @Test
    fun `dedicated pause clears ExoPlayer play intent during a rebuffer`() {
        val controller = controllerWithExoPlayer(playWhenReady = true)

        controller.onEvent(PlayerEvent.OnSetPlaybackPaused(paused = true), showPlaybackControls = false)

        assertFalse(requireNotNull(controller._exoPlayer).playWhenReady)
        verify { controller.userPausedManually = true }
    }

    @Test
    fun `the Pause key right after quick jumps jumps and then pauses`() {
        val pause = PauseIntent()
        val controller = controllerWithOpenJump(pause)

        controller.onEvent(PlayerEvent.OnSetPlaybackPaused(paused = true), showPlaybackControls = false)

        assertFalse(controller.seekSettle.open)
        assertFalse(requireNotNull(controller._exoPlayer).playWhenReady)
        assertTrue(pause.pausedByUser)
    }

    @Test
    fun `OK and Play right after quick jumps jump and play on`() {
        listOf(PlayerEvent.OnPlayPause, PlayerEvent.OnSetPlaybackPaused(paused = false)).forEach { key ->
            val pause = PauseIntent()
            val controller = controllerWithOpenJump(pause)

            controller.onEvent(key, showPlaybackControls = false)

            assertFalse(controller.seekSettle.open)
            assertTrue(requireNotNull(controller._exoPlayer).playWhenReady)
            assertFalse(pause.paused)
        }
    }

    /** Quick jumps are being collected and the film is held on the target. */
    private fun controllerWithOpenJump(pause: PauseIntent): PlayerRuntimeController {
        val controller = controllerWithExoPlayer(playWhenReady = false)
        val settle = SeekSettle().apply { press(playbackMs = 60_000L) }
        var held = true
        every { controller.hasRenderedFirstFrame } returns true
        every { controller.seekSettle } returns settle
        every { controller.seekSettleJob } returns null
        every { controller.scrubGlideJob } returns null
        every { controller.scrubTapBase } returns null
        every { controller.pendingPreviewSeekPosition } returns null
        every { controller.scrubHoldPaused } answers { held }
        every { controller.scrubHoldPaused = any() } answers { held = firstArg() }
        every { controller.userPausedManually } answers { pause.paused }
        every { controller.userPausedManually = any() } answers { pause.paused = firstArg() }
        return controller
    }

    @Test
    fun `a pause from outside is kept like the viewer's own and a play ends it`() {
        val pause = PauseIntent()
        val controller = controllerWithPause(pause, leaving = false)

        controller.onExoSessionPlayPause(false)
        assertTrue(pause.pausedByUser)

        controller.onExoSessionPlayPause(true)
        assertFalse(pause.paused)
    }

    @Test
    fun `a pause from outside ends the hold for a lost sound output`() {
        val pause = PauseIntent().apply { holdForOutput() }

        controllerWithPause(pause, leaving = false).onExoSessionPlayPause(false)

        assertTrue(pause.paused)
        assertFalse(pause.heldForOutput)
    }

    @Test
    fun `while the player is being left the session changes nothing`() {
        val pause = PauseIntent()

        controllerWithPause(pause, leaving = true).onExoSessionPlayPause(false)

        assertFalse(pause.paused)
    }

    @Test
    fun `a film paused from outside stays paused when it is ready again`() {
        val pause = PauseIntent()
        controllerWithPause(pause, leaving = false).onExoSessionPlayPause(false)

        val action = PlayerStartupPlaybackPolicy.onStateReady(
            PlayerStartupPlaybackPolicy.ReadyState(
                shouldEnforceAutoplayOnFirstReady = false,
                hasRenderedFirstFrame = true,
                userPausedManually = pause.paused,
                startPaused = false,
                isTunneledPlayback = false,
            )
        ).action

        assertEquals(PlayerStartupPlaybackPolicy.ReadyAction.None, action)
    }

    private fun controllerWithPause(pause: PauseIntent, leaving: Boolean): PlayerRuntimeController {
        val controller = mockk<PlayerRuntimeController>(relaxed = true)
        every { controller.exitState.pending } returns leaving
        every { controller.onSessionPlayPause } returns {}
        every { controller.userPausedManually = any() } answers { pause.paused = firstArg() }
        return controller
    }

    @Test
    fun `manual pause during a rebuffer notifies the active addon`() {
        verifyExplicitPauseNotification(Player.STATE_BUFFERING, hasRenderedFirstFrame = true, expectedCount = 1)
    }

    @Test
    fun `manual pause before the first frame does not notify the active addon`() {
        verifyExplicitPauseNotification(Player.STATE_BUFFERING, hasRenderedFirstFrame = false, expectedCount = 0)
    }

    @Test
    fun `manual pause while playing leaves addon notification to the player listener`() {
        verifyExplicitPauseNotification(Player.STATE_READY, hasRenderedFirstFrame = true, expectedCount = 0)
    }

    private fun verifyExplicitPauseNotification(
        playbackState: Int,
        hasRenderedFirstFrame: Boolean,
        expectedCount: Int,
    ) {
        val controller = controllerWithExoPlayer(playWhenReady = true, playbackState = playbackState)
        val target = AddonPlayerEventTarget("tv", "fixture")
        val dispatcher = mockk<AddonEventDispatcher>(relaxed = true)
        every { controller.hasRenderedFirstFrame } returns hasRenderedFirstFrame
        every { controller.contentType } returns target.type
        every { controller.currentVideoId } returns target.videoId
        every { controller.activeAddonPlayerEventTarget } returns target
        every { controller.addonEventDispatcher } returns dispatcher
        every { controller._playbackTimeline } returns MutableStateFlow(PlaybackTimelineState(isLive = true))

        controller.onEvent(PlayerEvent.OnPlayPause, showPlaybackControls = false)

        verify(exactly = expectedCount) { dispatcher.player(target, AddonPlayerAction.PAUSE, any(), any()) }
    }

    private fun controllerWithExoPlayer(
        playWhenReady: Boolean,
        playbackState: Int = Player.STATE_BUFFERING,
    ): PlayerRuntimeController {
        var playIntent = playWhenReady
        val player = mockk<ExoPlayer>(relaxed = true)
        every { player.playbackState } returns playbackState
        every { player.isPlaying } answers { playbackState == Player.STATE_READY && playIntent }
        every { player.playWhenReady } answers { playIntent }
        every { player.pause() } answers { playIntent = false }
        every { player.play() } answers { playIntent = true }

        val controller = mockk<PlayerRuntimeController>(relaxed = true)
        every { controller.currentInternalPlayerEngine } returns InternalPlayerEngine.EXOPLAYER
        every { controller._exoPlayer } returns player
        every { controller._uiState } returns MutableStateFlow(PlayerUiState())
        every { controller._playbackTimeline } returns MutableStateFlow(PlaybackTimelineState(isLive = true))
        every { controller.deferredAutoAddonSubtitle } returns null

        return controller
    }
}
