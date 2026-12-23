package com.nuvio.tv.ui.screens.detail

import org.junit.Assert.assertEquals
import org.junit.Test

class DetailPageRevealTest {
    private fun assertSpan(start: Float, end: Float, span: ClosedFloatingPointRange<Float>) {
        assertEquals(start, span.start, 0.001f)
        assertEquals(end, span.endInclusive, 0.001f)
    }

    @Test fun `a span that fits is left alone`() {
        assertSpan(-404f, 724f, fitRevealSpan(start = -404f, end = 724f, mustEnd = 520f, viewport = 1440f))
    }

    @Test fun `no viewport yet leaves the span alone`() {
        assertSpan(-404f, 724f, fitRevealSpan(start = -404f, end = 724f, mustEnd = 520f, viewport = 0f))
    }

    @Test fun `season posters stay whole when the synopsis below does not fit`() {
        assertSpan(-404f, 676f, fitRevealSpan(start = -404f, end = 724f, mustEnd = 520f, viewport = 1080f))
    }

    @Test fun `the focused episode card stays whole before the season row`() {
        assertSpan(-344f, 520f, fitRevealSpan(start = -404f, end = 724f, mustEnd = 520f, viewport = 864f))
    }

    @Test fun `the Episodes heading gives way after the synopsis and before the posters`() {
        assertSpan(-464f, 616f, fitRevealSpan(start = -464f, end = 724f, mustEnd = 520f, viewport = 1080f))
        assertSpan(-404f, 520f, fitRevealSpan(start = -464f, end = 724f, mustEnd = 520f, viewport = 924f))
    }

    @Test fun `a focused season row keeps its top and gives up the episodes below`() {
        assertSpan(0f, 1080f, fitRevealSpan(start = 0f, end = 1128f, mustEnd = 404f, viewport = 1080f))
    }

    @Test fun `a part that must show and is taller than the viewport keeps its end`() {
        assertSpan(-100f, 300f, fitRevealSpan(start = -500f, end = 600f, mustEnd = 300f, viewport = 400f))
    }

    @Test fun `with the synopsis block shown the block stays and the season posters give way`() {
        val mustEnd = episodeRowMustEnd(cardTop = 20f, cardBottom = 520f, rowBottom = 724f, blockShown = true, viewport = 1080f)
        assertEquals(724f, mustEnd, 0.001f)
        assertSpan(-356f, 724f, fitRevealSpan(start = -464f, end = 724f, mustEnd = mustEnd, viewport = 1080f))
    }

    @Test fun `without the synopsis block the card bottom is all that must show`() {
        assertEquals(520f, episodeRowMustEnd(cardTop = 20f, cardBottom = 520f, rowBottom = 724f, blockShown = false, viewport = 1080f), 0.001f)
    }

    @Test fun `a block too tall for the screen never pushes the card top off`() {
        val mustEnd = episodeRowMustEnd(cardTop = 20f, cardBottom = 520f, rowBottom = 1400f, blockShown = true, viewport = 1080f)
        assertEquals(1100f, mustEnd, 0.001f)
        assertSpan(20f, 1100f, fitRevealSpan(start = -464f, end = 1400f, mustEnd = mustEnd, viewport = 1080f))
    }

    @Test fun `no viewport yet keeps the card bottom`() {
        assertEquals(520f, episodeRowMustEnd(cardTop = 20f, cardBottom = 520f, rowBottom = 724f, blockShown = true, viewport = 0f), 0.001f)
    }

    @Test fun `centring a tall item that fits is held so its top stays on screen`() {
        val offset = 300f
        val size = 1000f
        val container = 1080f
        val centred = offset + size / 2f - container * 0.42f
        val distance = keepFittingItemInView(centred, offset, size, container)
        assertEquals(300f, distance, 0.001f)
        assertEquals(0f, offset - distance, 0.001f)
    }

    @Test fun `centring a tall item that fits is held so its bottom stays on screen`() {
        val distance = keepFittingItemInView(distance = -400f, offset = -100f, size = 1000f, containerSize = 1080f)
        assertEquals(-180f, distance, 0.001f)
    }

    @Test fun `small items keep the normal scroll`() {
        assertEquals(120f, keepFittingItemInView(distance = 120f, offset = 600f, size = 300f, containerSize = 1080f), 0.001f)
    }

    @Test fun `items taller than the viewport keep the normal scroll`() {
        assertEquals(450f, keepFittingItemInView(distance = 450f, offset = 200f, size = 1400f, containerSize = 1080f), 0.001f)
    }

    @Test fun `no container size keeps the normal scroll`() {
        assertEquals(450f, keepFittingItemInView(distance = 450f, offset = 200f, size = 400f, containerSize = 0f), 0.001f)
    }

    private fun edge(
        down: Boolean = true, nothingBelow: Boolean = true, onButtons: Boolean = true,
        readMore: Boolean = false, canScrollDown: Boolean = true, scrolled: Boolean = false
    ) = heroEdgeFor(down, nothingBelow, onButtons, readMore, canScrollDown, scrolled)

    @Test
    fun `with nothing below the hero Down shows its last rows and Up goes back`() {
        assertEquals(HeroEdge.BOTTOM, edge())
        assertEquals(HeroEdge.BOTTOM, edge(onButtons = false, readMore = true))
        assertEquals(HeroEdge.TOP, edge(down = false, scrolled = true))
    }

    @Test
    fun `Down goes to Read more first, and focus moves the page when there is a section below`() {
        assertEquals(null, edge(readMore = true))
        assertEquals(null, edge(nothingBelow = false))
        assertEquals(null, edge(canScrollDown = false))
        assertEquals(null, edge(down = false))
        assertEquals(null, edge(down = false, onButtons = false, scrolled = true))
    }
}
