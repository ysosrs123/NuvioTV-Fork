package com.nuvio.tv.ui.v2.atmosphere

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.layout.LayoutCoordinates
import com.nuvio.tv.core.atmosphere.motion.AtmosEnv
import com.nuvio.tv.core.atmosphere.motion.AtmosMotion
import com.nuvio.tv.core.atmosphere.motion.AtmosSink
import io.mockk.mockk
import java.lang.ref.WeakReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AtmosphereFocusStageTest {
    private class Still : AtmosMotion {
        override val env = AtmosEnv()
        override val moodNames = listOf("still")
        override val moodName = "still"
        override fun setMood(name: String, seconds: Float) {}
        override fun step(dt: Float) {}
        override fun draw(sink: AtmosSink) {}
    }

    private fun reads(block: () -> Unit): Set<Any> {
        val seen = HashSet<Any>()
        Snapshot.observe(readObserver = { seen += it }, block = block)
        return seen
    }

    @Test
    fun `pages opened and closed again are not kept by their cards' places`() {
        val stage = AtmosphereFocusStage()
        val pages = List(6) { WeakReference(openPage(stage)) }
        val end = System.currentTimeMillis() + 10_000
        while (pages.any { it.get() != null } && System.currentTimeMillis() < end) {
            System.gc()
            Thread.sleep(20)
        }
        assertEquals(0, pages.count { it.get() != null })
    }

    @Test
    fun `a card on screen keeps its place`() {
        val stage = AtmosphereFocusStage()
        val card = Any()
        val placed = PagePlace(card)
        stage.placeFor(card).coords = placed
        System.gc()
        assertSame(placed, stage.placeFor(card).coords)
    }

    /** As on a page: the place reaches the card it belongs to. */
    private class PagePlace(val card: Any) : LayoutCoordinates by anyPlace

    private class CardOf(val page: Any)

    private fun openPage(stage: AtmosphereFocusStage): Any {
        val page = Any()
        repeat(10) {
            val card = CardOf(page)
            stage.placeFor(card).coords = PagePlace(card)
        }
        return page
    }

    private companion object {
        val anyPlace = mockk<LayoutCoordinates>()
    }

    @Test
    fun `a card without the focus reads nothing that changes each frame`() {
        val stage = AtmosphereFocusStage()
        stage.motion = Still()
        val card = Any()
        assertTrue(reads { assertNull(stage.motionFor(card, focused = false)) }.isEmpty())
    }

    @Test
    fun `the focused card follows the frame clock, and waits for a motion without it`() {
        val stage = AtmosphereFocusStage()
        val card = Any()
        val waiting = reads { assertNull(stage.motionFor(card, focused = true)) }
        assertFalse(stage.frame in waiting)
        assertEquals(1, waiting.size)
        val motion = Still()
        stage.motion = motion
        assertTrue(stage.frame in reads { assertSame(motion, stage.motionFor(card, focused = true)) })
    }

    @Test
    fun `each new card bumps the serial and leaving hands the focus back`() {
        val stage = AtmosphereFocusStage()
        val motion = Still()
        stage.motion = motion
        val first = Any()
        val second = Any()
        stage.take(first, 157f, 236f)
        stage.take(first, 157f, 236f)
        assertEquals(1, motion.env.focusSerial)
        assertTrue(motion.env.hasFocus)
        assertEquals(157f, motion.env.focusW, 0f)
        stage.take(second, 300f, 170f)
        assertEquals(2, motion.env.focusSerial)
        stage.leave(first)
        assertTrue(motion.env.hasFocus)
        stage.leave(second)
        assertFalse(motion.env.hasFocus)
        stage.clear()
        assertNull(stage.motion)
    }

    @Test
    fun `card effects are sized by the card's own density, so they follow the interface scale`() {
        val screen = 1920f / 960f
        assertEquals(2f, atmosCardScale(2f, screen), 0f)
        assertEquals(2.4f, atmosCardScale(2.4f, screen), 0f)
        assertEquals(1.7f, atmosCardScale(1.7f, screen), 0f)
        val wide = 157f * 2.4f
        assertEquals(157f, wide / atmosCardScale(2.4f, screen), 1e-3f)
        assertEquals(screen, atmosCardScale(0f, screen), 0f)
        assertEquals(screen, atmosCardScale(Float.NaN, screen), 0f)
    }

    @Test
    fun `poster cards and the wide continue watching cards carry the effect through the one modifier, text-under-art cards do not`() {
        val root = listOf(java.io.File("src/main"), java.io.File("app/src/main")).first { it.isDirectory }
        val rows = java.io.File(root, "java/com/nuvio/tv/ui/screens/home/ModernHomeRows.kt").readText()
        val poster = rows.substringAfter("private fun ModernCarouselCard(")
        val wide = rows.substringAfter("private fun ModernContinueWatchingRowItem(").substringBefore("private fun ModernCatalogRowItem(")
        assertTrue(".atmosphereFocusDetail(atmosphereStage, focusedState)" in poster)
        assertTrue(".atmosphereFocusDetail(atmosphereStage, isCardFocusedState)" in wide)
        assertTrue(".takeIf { continueWatchingCardStyle != ContinueWatchingCardStyle.POSTER }" in wide)
        assertEquals(2, Regex("""\.atmosphereFocusDetail\(""").findAll(rows).count())
        assertEquals(2, Regex("""LocalAtmosphereFocusStage\.current""").findAll(rows).count())
    }
}
