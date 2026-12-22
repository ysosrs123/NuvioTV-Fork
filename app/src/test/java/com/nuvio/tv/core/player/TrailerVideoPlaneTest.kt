package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Test

class TrailerVideoPlaneTest {
    @Test fun `unset or unknown values keep today's plane`() {
        for (value in listOf(null, "", "0", "texture", "off", "surfaceview", "2")) {
            assertEquals(value.toString(), TrailerVideoPlane.TEXTURE, TrailerVideoPlane.fromProperty(value))
        }
    }

    @Test fun `surface or 1 turns the video plane on, in any case and with stray spaces`() {
        for (value in listOf("surface", "SURFACE", " Surface ", "1", " 1\n")) {
            assertEquals(value, TrailerVideoPlane.SURFACE, TrailerVideoPlane.fromProperty(value))
        }
    }

    @Test fun `reading the switch off a device falls back to today's plane`() {
        assertEquals(TrailerVideoPlane.TEXTURE, TrailerVideoPlane.current())
    }

    @Test fun `a video plane is shown fully or not at all while a texture fades`() {
        assertEquals(0f, TrailerVideoPlane.SURFACE.shownAlpha(0f), 0f)
        assertEquals(1f, TrailerVideoPlane.SURFACE.shownAlpha(0.15f), 0f)
        assertEquals(1f, TrailerVideoPlane.SURFACE.shownAlpha(1f), 0f)
        assertEquals(0f, TrailerVideoPlane.TEXTURE.shownAlpha(0f), 0f)
        assertEquals(0.15f, TrailerVideoPlane.TEXTURE.shownAlpha(0.15f), 0f)
        assertEquals(1f, TrailerVideoPlane.TEXTURE.shownAlpha(1f), 0f)
    }

    @Test fun `log names tell the two planes apart`() {
        assertEquals("texture", TrailerVideoPlane.TEXTURE.logName)
        assertEquals("surface", TrailerVideoPlane.SURFACE.logName)
    }
}
