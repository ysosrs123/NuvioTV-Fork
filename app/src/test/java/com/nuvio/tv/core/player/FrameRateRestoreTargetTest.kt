package com.nuvio.tv.core.player

import com.nuvio.tv.data.repository.PlaybackReportLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameRateRestoreTargetTest {

    private fun mode(id: Int, hz: Float, w: Int = 3840, h: Int = 2160) =
        FrameRateUtils.DisplayModeSpec(id, w, h, hz)

    private val saved = mode(217, 60f)

    @Test
    fun savedIdStillNamesTheSameMode_isRestoredById() {
        val choice = FrameRateUtils.chooseRestoreMode(saved, listOf(mode(216, 59.94f), mode(217, 60f), mode(222, 23.976f)))
        assertEquals(FrameRateUtils.RestoreChoice(217, "id"), choice)
    }

    @Test
    fun renumberedModes_sameModeUnderANewId_isRestoredByMatch() {
        val choice = FrameRateUtils.chooseRestoreMode(saved, listOf(mode(245, 59.94f), mode(246, 60.000004f), mode(251, 23.976f)))
        assertEquals(FrameRateUtils.RestoreChoice(246, "match"), choice)
    }

    @Test
    fun sameIdNowNamesAnotherMode_isNotUsed() {
        val choice = FrameRateUtils.chooseRestoreMode(saved, listOf(mode(217, 23.976f), mode(230, 60f)))
        assertEquals(FrameRateUtils.RestoreChoice(230, "match"), choice)
    }

    @Test
    fun sameIdAtAnotherSize_isNotUsed() {
        val choice = FrameRateUtils.chooseRestoreMode(saved, listOf(mode(217, 60f, 1920, 1080)))
        assertEquals(FrameRateUtils.RestoreChoice(0, "default"), choice)
    }

    @Test
    fun nothingMatches_handsBackToTheSystemDefault() {
        val choice = FrameRateUtils.chooseRestoreMode(saved, listOf(mode(300, 23.976f), mode(301, 59.94f)))
        assertEquals(0, choice.modeId)
        assertEquals("default", choice.by)
    }

    @Test
    fun emptyModeList_handsBackToTheSystemDefault() {
        assertEquals(0, FrameRateUtils.chooseRestoreMode(saved, emptyList()).modeId)
    }

    @Test
    fun reportLog_keepsTheRestoreLines() {
        val kept = PlaybackReportLog.keep(
            listOf(
                "12-05 16:20:11.100 I/FrameRateUtils( 3421): AFR_RESTORE: order=decoder_released_first waitMs=120",
                "12-05 16:20:11.120 I/FrameRateUtils( 3421): AFR_RESTORE: asked mode=217 from=222",
                "12-05 16:20:11.130 D/FrameRateUtils( 3421): Switching display mode: 60.0Hz -> 23.976Hz"
            )
        )
        assertEquals(2, kept.size)
        assertTrue(kept.all { "AFR_RESTORE" in it })
    }
}
