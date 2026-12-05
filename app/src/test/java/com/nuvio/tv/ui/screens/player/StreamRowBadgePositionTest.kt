package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.core.streams.StreamBadgePlacement
import com.nuvio.tv.domain.model.StreamBadge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamRowBadgePositionTest {
    private val image = StreamBadge(name = "4K", imageURL = "https://example.com/4k.png")
    private val label = StreamBadge(name = "Complete", tagStyle = StreamBadge.STYLE_LABEL)

    @Test
    fun `no badges and nothing to wait for draws no badge row`() {
        assertNull(streamRowBadgePosition(badgesShown = false, reserveSpace = false, StreamBadgePlacement.BOTTOM))
        assertNull(streamRowBadgePosition(badgesShown = false, reserveSpace = false, StreamBadgePlacement.TOP))
    }

    @Test
    fun `badges follow the placement chosen for the sources page`() {
        assertEquals(StreamBadgePlacement.BOTTOM, streamRowBadgePosition(true, false, StreamBadgePlacement.BOTTOM))
        assertEquals(StreamBadgePlacement.TOP, streamRowBadgePosition(true, false, StreamBadgePlacement.TOP))
    }

    @Test
    fun `space is held while badges are still being matched`() {
        assertEquals(StreamBadgePlacement.BOTTOM, streamRowBadgePosition(false, true, StreamBadgePlacement.BOTTOM))
        assertEquals(StreamBadgePlacement.TOP, streamRowBadgePosition(false, true, StreamBadgePlacement.TOP))
    }

    @Test
    fun `with Show in player off the source rows draw no badges and hold no space`() {
        assertFalse(streamRowShowsBadges(showInPlayer = false, listOf(image), usenetLabels = true))
        assertTrue(streamRowShowsBadges(showInPlayer = true, listOf(image), usenetLabels = false))
    }

    @Test
    fun `only badges the chip row draws count`() {
        assertTrue(streamRowHasBadges(listOf(image), usenetLabels = false))
        assertFalse(streamRowHasBadges(listOf(label), usenetLabels = false))
        assertTrue(streamRowHasBadges(listOf(label), usenetLabels = true))
        assertFalse(streamRowHasBadges(listOf(StreamBadge(name = "Plain")), usenetLabels = true))
        assertFalse(streamRowHasBadges(emptyList(), usenetLabels = true))
    }
}
