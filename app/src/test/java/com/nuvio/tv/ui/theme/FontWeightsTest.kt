package com.nuvio.tv.ui.theme

import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.ResourceFont
import com.nuvio.tv.domain.model.AppFont
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalTextApi::class)
class FontWeightsTest {
    @Test
    fun `every weight of every app font is set in its file, not only named`() {
        for (font in AppFont.entries) {
            val fonts = (getFontFamily(font) as FontListFontFamily).fonts.map { it as ResourceFont }
            for (one in fonts) {
                val set = one.variationSettings.settings.associate { it.axisName to it.toVariationValue(null) }
                assertEquals("$font ${one.weight}", mapOf("wght" to one.weight.weight.toFloat()), set)
            }
            val upright = fonts.filter { it.style == FontStyle.Normal }.map { it.weight }
            assertEquals("$font", listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold), upright)
        }
    }
}
