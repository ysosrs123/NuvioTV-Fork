package com.nuvio.tv.ui.v2.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettledGlassTest {
    private val root = listOf(java.io.File("src/main/java"), java.io.File("app/src/main/java")).first { it.isDirectory }
    private fun source(path: String) = java.io.File(root, "com/nuvio/tv/ui/$path").readText().replace("\r\n", "\n")

    @Test
    fun `nothing is left out before the lens and its middle have finished fading in`() {
        val lens = LiquidLens.Lens(capsule = false, screenWidth = 1920, screenHeight = 1080)
        assertFalse(lens.settled)
        assertFalse(lens.coversAll)
        val open = source("v2/components/LiquidGlass.kt").substringAfter("private suspend fun openLens(").substringBefore("suspend fun warmUp()")
        assertTrue(open.indexOf("lens.shown.animateTo(1f") < open.indexOf("easing?.join()"))
        assertTrue(open.indexOf("easing?.join()") < open.indexOf("lens.settled = true"))
    }

    @Test
    fun `once it has, the stand-in is left out, but never under the notice pill`() {
        val pane = LiquidLens.Lens(capsule = false, screenWidth = 1920, screenHeight = 1080)
        val pill = LiquidLens.Lens(capsule = true, screenWidth = 1920, screenHeight = 1080)
        pane.settled = true
        pill.settled = true
        assertTrue(pane.coversAll)
        assertFalse(pill.coversAll)
    }
}
