package com.nuvio.tv.ui.screens.profile

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileCardWidthTest {
    @Test
    fun `six cards share a row that is too narrow for them`() {
        val gap = 12.dp
        val row = 770.dp
        val card = profileCardWidth(compact = true, itemCount = 6, maxWidth = row, itemGap = gap)
        assertTrue(card < 128.dp)
        assertEquals(row.value, card.value * 6 + gap.value * 5, 0.01f)
    }

    @Test
    fun `cards keep their size where they fit`() {
        assertEquals(128.dp, profileCardWidth(compact = true, itemCount = 6, maxWidth = 880.dp, itemGap = 12.dp))
        assertEquals(152.dp, profileCardWidth(compact = false, itemCount = 4, maxWidth = 880.dp, itemGap = 20.dp))
    }

    @Test
    fun `the picture shrinks only with a card too narrow for it`() {
        assertEquals(1f, profilePictureFit(compact = true, cardWidth = 128.dp), 0f)
        assertEquals(1f, profilePictureFit(compact = false, cardWidth = 152.dp), 0f)
        assertEquals(0.9f, profilePictureFit(compact = true, cardWidth = 113.6.dp), 0.001f)
    }
}
