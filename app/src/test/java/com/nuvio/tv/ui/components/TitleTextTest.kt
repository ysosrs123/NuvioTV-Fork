package com.nuvio.tv.ui.components

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class TitleTextTest {
    @Test fun `standard keeps the theme's own style`() {
        val style = TextStyle(fontSize = 28.sp, lineHeight = 36.sp)
        assertSame(style, scaledTitle(style, TitleTextSize.STANDARD))
    }

    @Test fun `larger sizes scale the font and the line height together`() {
        val scaled = scaledTitle(TextStyle(fontSize = 28.sp, lineHeight = 36.sp), TitleTextSize.EXTRA_LARGE)
        assertEquals(28f * 1.55f, scaled.fontSize.value, 0.01f)
        assertEquals(36f * 1.55f, scaled.lineHeight.value, 0.01f)
    }

    @Test fun `an unset line height stays unset`() {
        val scaled = scaledTitle(TextStyle(fontSize = 28.sp), TitleTextSize.LARGE)
        assertEquals(TextUnit.Unspecified, scaled.lineHeight)
    }

    @Test fun `unknown or missing stored size falls back to standard`() {
        assertEquals(TitleTextSize.STANDARD, TitleTextSize.fromKey(null))
        assertEquals(TitleTextSize.STANDARD, TitleTextSize.fromKey("huge"))
        assertEquals(TitleTextSize.EXTRA_LARGE, TitleTextSize.fromKey("extra_large"))
    }
}
