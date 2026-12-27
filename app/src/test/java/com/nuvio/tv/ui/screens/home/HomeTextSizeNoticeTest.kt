package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.DeviceUiPreferences
import com.nuvio.tv.domain.model.UiScaleMode
import com.nuvio.tv.ui.v2.diagnostics.UiCanvasSnapshot
import com.nuvio.tv.ui.v2.scale.UiScaleResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeTextSizeNoticeTest {
    private val resolver = UiScaleResolver()
    private fun manual(percent: Int) = DeviceUiPreferences(uiScaleMode = UiScaleMode.MANUAL, manualUiScalePercent = percent)
    private fun tuned(percent: Int) = DeviceUiPreferences(autoScaleFineTunePercent = percent)

    @Test
    fun `the automatic size is the one Arc draws at without a correction`() {
        for ((width, density) in listOf(1920 to 2f, 1920 to 1.5f, 1920 to 1f, 3840 to 4f)) {
            val height = width * 9 / 16
            val dp = width / density
            val canvas = UiCanvasSnapshot(width, height, density, (density * 160).toInt(), dp.toInt(), (dp * 9 / 16).toInt(), 1, width, height, 60f)
            assertEquals(resolver.resolve(canvas, DeviceUiPreferences()).percent, resolver.automaticPercent(dp, dp * 9 / 16))
        }
    }

    @Test
    fun `only somebody who made Arc larger is asked`() {
        assertTrue(madeLarger(manual(100), automaticPercent = 75))
        assertFalse(madeLarger(manual(100), automaticPercent = 100))
        assertFalse(madeLarger(manual(75), automaticPercent = 75))
        assertFalse(madeLarger(manual(85), automaticPercent = 100))
        assertTrue(madeLarger(tuned(5), automaticPercent = 100))
        assertFalse(madeLarger(tuned(0), automaticPercent = 75))
        assertFalse(madeLarger(tuned(-5), automaticPercent = 75))
    }

    @Test
    fun `the normal size is Arc's own again and changes nothing else`() {
        val before = manual(115).copy(autoScaleFineTunePercent = 8, qualityAssessmentKey = "kept")
        val after = before.atNormalSize()
        assertFalse(madeLarger(after, automaticPercent = 75))
        assertEquals(before.copy(uiScaleMode = UiScaleMode.AUTOMATIC, autoScaleFineTunePercent = 0), after)
    }
}
