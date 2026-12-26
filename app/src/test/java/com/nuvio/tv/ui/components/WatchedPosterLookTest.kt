package com.nuvio.tv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class WatchedPosterLookTest {
    @Test fun aDimmedPosterKeepsFortyPercentColourAtEightyPercentOpacity() {
        assertEquals(0.4f, watchedPosterSaturation(1f), 0.0001f)
        assertEquals(0.8f, watchedPosterOpacity(1f), 0.0001f)
    }

    @Test fun aFocusedOrUnwatchedPosterIsLeftAlone() {
        assertEquals(1f, watchedPosterSaturation(0f), 0.0001f)
        assertEquals(1f, watchedPosterOpacity(0f), 0.0001f)
        assertNull(watchedPosterFilter(0f))
    }

    @Test fun halfwayThroughTheFadeIsHalfwayBetween() {
        assertEquals(0.7f, watchedPosterSaturation(0.5f), 0.0001f)
        assertEquals(0.9f, watchedPosterOpacity(0.5f), 0.0001f)
    }

    @Test fun noirLeavesAFocusedPosterInColourAndGreysTheRest() {
        assertNull(watchedPosterFilter(0f, 0f))
        val grey = watchedPosterFilter(0f, 1f)
        assertNotNull(grey)
        assertSame(grey, watchedPosterFilter(1f, 1f))
        assertNotNull(watchedPosterFilter(0f, 0.5f))
    }

    @Test
    fun `under Noir the hero's title logo and its trailer are black and white too`() {
        val main = listOf(java.io.File("src/main/java"), java.io.File("app/src/main/java")).first { it.isDirectory }
        val hero = java.io.File(main, "com/nuvio/tv/ui/screens/home/ModernHomeHero.kt").readText()
        val trailer = java.io.File(main, "com/nuvio/tv/ui/components/TrailerPlayer.kt").readText()
        org.junit.Assert.assertTrue("colorFilter = noirHeroFilter()" in hero)
        org.junit.Assert.assertTrue("if (noir) TrailerVideoPlane.TEXTURE else TrailerVideoPlane.current()" in hero)
        org.junit.Assert.assertEquals(2, Regex("""keepPrevious = keepPreviousArt""").findAll(hero).count())
        org.junit.Assert.assertTrue("texture.setLayerPaint(if (noirGrey) noirTrailerPaint else TrailerColourFix.paint)" in trailer)
        org.junit.Assert.assertTrue("val noirGrey = LocalNoirPosters.current" in trailer)
    }
}
