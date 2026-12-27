package com.nuvio.tv.ui.screens.home

import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.nuvio.tv.ui.theme.NuvioTypography
import com.nuvio.tv.ui.theme.buildNuvioTextStyles
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalTvMaterial3Api::class)
class ModernRowTitleStyleTest {
    @Test
    fun `the row title and the glide that measures it use the interface's own row title`() {
        for (arc in listOf(false, true)) {
            val styles = buildNuvioTextStyles(NuvioTypography, arc)
            val style = modernRowTitleStyle(styles, "Popular")

            assertEquals(styles.homeRowTitle.fontSize, style.fontSize)
            assertEquals(styles.homeRowTitle.lineHeight, style.lineHeight)
            assertEquals(FontWeight.SemiBold, style.fontWeight)
        }
    }

    @Test
    fun `an Arabic row title reads from the right`() {
        val styles = buildNuvioTextStyles(NuvioTypography, arc = true)

        assertEquals(TextDirection.Rtl, modernRowTitleStyle(styles, "\u0634\u0627\u0626\u0639").textDirection)
    }
}
