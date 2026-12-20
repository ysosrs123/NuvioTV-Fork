package com.nuvio.tv.ui.screens.player

import androidx.media3.ui.AspectRatioFrameLayout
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
    fun unknownShapeGivesNoBounds() {
        assertNull(croppedVideoEdges(1920f, 1080f, null))
        assertNull(croppedVideoEdges(0f, 1080f, 2.4f))
    }
}
