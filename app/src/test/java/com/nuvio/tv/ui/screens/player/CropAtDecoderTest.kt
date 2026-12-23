package com.nuvio.tv.ui.screens.player

import androidx.media3.common.Player
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CropAtDecoderTest {

    @Test
    fun cropIsDoneByTheDecoderOnlyForSquarePixelsWithoutTunneling() {
        assertTrue(exoCropsAtDecoder(false, AspectMode.FULL_SCREEN, 1f))
        assertFalse(exoCropsAtDecoder(true, AspectMode.FULL_SCREEN, 1f))
        assertFalse(exoCropsAtDecoder(false, AspectMode.FULL_SCREEN, 1.333f))
        AspectMode.entries.filter { it != AspectMode.FULL_SCREEN }.forEach {
            assertFalse(it.name, exoCropsAtDecoder(false, it, 1f))
        }
    }

    @Test
    fun cropAtDecoderFillsTheScreenAndOtherwiseTheSurfaceStaysFit() {
        assertEquals(
            AspectRatioFrameLayout.RESIZE_MODE_FILL,
            PlayerDisplayModeUtils.exoSurfaceResizeMode(false, false, cropAtDecoder = true)
        )
        assertEquals(
            AspectRatioFrameLayout.RESIZE_MODE_FIT,
            PlayerDisplayModeUtils.exoSurfaceResizeMode(false, false, cropAtDecoder = false)
        )
    }

    @Test
    fun widePictureReachesPastTheSidesAndKeepsItsShape() {
        val (left, top, right, bottom) = croppedVideoEdges(1920f, 1080f, 2.4f)!!
        assertEquals(0f, top, 0.01f)
        assertEquals(1080f, bottom, 0.01f)
        assertEquals(2592f, right - left, 0.01f)
        assertEquals(-336f, left, 0.01f)
        assertEquals(2.4f, (right - left) / (bottom - top), 0.001f)
    }

    @Test
    fun narrowPictureReachesPastTopAndBottom() {
        val (left, top, right, bottom) = croppedVideoEdges(1920f, 1080f, 4f / 3f)!!
        assertEquals(0f, left, 0.01f)
        assertEquals(1920f, right, 0.01f)
        assertEquals(1440f, bottom - top, 0.01f)
        assertEquals(-180f, top, 0.01f)
    }

    @Test
    fun pausedPictureIsRedrawnWhenTheScalingChanges() {
        assertEquals(59_999L, redrawSeek(player()))
        assertEquals(1L, redrawSeek(player(positionMs = 0L)))
        assertEquals(59_999L, redrawSeek(player(state = Player.STATE_BUFFERING)))
    }

    @Test
    fun nothingIsRedrawnWhenItIsNotNeededOrWouldMovePlayback() {
        assertNull(redrawSeek(player(playWhenReady = true)))
        assertNull(redrawSeek(player(state = Player.STATE_IDLE)))
        assertNull(redrawSeek(player(state = Player.STATE_ENDED)))
        assertNull(redrawSeek(player(renderedFrames = 0)))
        assertNull(redrawSeek(player(seekable = false)))
        assertNull(redrawSeek(player(live = true)))
    }

    @Test
    fun redrawNeverSeeksToTheSameMillisecond() {
        listOf(0L, 1L, 2L, 5_000L).forEach {
            val target = pausedRedrawPositionMs(it)
            assertTrue(target != it && target >= 0L)
        }
    }

    private fun player(
        state: Int = Player.STATE_READY,
        playWhenReady: Boolean = false,
        renderedFrames: Int = 40,
        positionMs: Long = 60_000L,
        seekable: Boolean = true,
        live: Boolean = false
    ): ExoPlayer = mockk<ExoPlayer>(relaxed = true).also {
        every { it.playbackState } returns state
        every { it.playWhenReady } returns playWhenReady
        every { it.videoDecoderCounters } returns DecoderCounters().apply { renderedOutputBufferCount = renderedFrames }
        every { it.currentPosition } returns positionMs
        every { it.isCurrentMediaItemSeekable } returns seekable
        every { it.isCurrentMediaItemLive } returns live
    }

    private fun redrawSeek(player: ExoPlayer): Long? {
        val seeks = mutableListOf<Long>()
        every { player.seekTo(capture(seeks)) } returns Unit
        player.redrawPausedFrameForScaling()
        return seeks.singleOrNull()
    }

    @Test
    fun unknownShapeGivesNoBounds() {
        assertNull(croppedVideoEdges(1920f, 1080f, null))
        assertNull(croppedVideoEdges(0f, 1080f, 2.4f))
    }
}
