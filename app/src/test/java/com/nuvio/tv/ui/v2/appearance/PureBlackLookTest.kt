package com.nuvio.tv.ui.v2.appearance

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.nuvio.tv.ui.theme.ThemeColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PureBlackLookTest {
    @Test
    fun `a light accent is the pill, a dark one gives near-white`() {
        assertEquals(ThemeColors.Silver.secondary, PureBlackLook.pill(ThemeColors.Silver.secondary))
        assertEquals(ThemeColors.White.secondary, PureBlackLook.pill(ThemeColors.White.secondary))
        assertEquals(Color(0xFFE6E8EB), PureBlackLook.pill(ThemeColors.Crimson.secondary))
        assertEquals(Color(0xFFE6E8EB), PureBlackLook.pill(ThemeColors.Ocean.secondary))
    }

    @Test
    fun `dark text stays readable on every pill`() {
        listOf(ThemeColors.Silver, ThemeColors.White, ThemeColors.Amber, ThemeColors.Rose, ThemeColors.Emerald, ThemeColors.Violet)
            .forEach { palette ->
                val pill = PureBlackLook.pill(palette.secondary)
                val contrast = (pill.luminance() + .05f) / (PureBlackLook.PillText.luminance() + .05f)
                assertTrue("${palette.secondary} gives $contrast", contrast >= 7f)
            }
    }

    @Test
    fun `the line is a fine white line`() {
        assertEquals(.12f, PureBlackLook.Line.alpha, 1f / 255f)
    }
}
