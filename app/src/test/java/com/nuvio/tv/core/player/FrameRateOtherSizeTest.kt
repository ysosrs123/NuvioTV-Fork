package com.nuvio.tv.core.player

import com.nuvio.tv.core.player.FrameRateUtils.DisplayModeSpec
import com.nuvio.tv.core.player.FrameRateUtils.FilmDynamicRange
import com.nuvio.tv.core.player.FrameRateUtils.FrameRateDetection
import com.nuvio.tv.core.player.FrameRateUtils.OtherSizes
import com.nuvio.tv.data.local.FrameRateMatchingMode
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.ui.screens.player.filmDynamicRange
import com.nuvio.tv.ui.screens.settings.otherSizesRowShown
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameRateOtherSizeTest {

    private val film = 24000f / 1001f
    private val sdrOn = OtherSizes(enabled = true, dynamicRange = FilmDynamicRange.SDR)

    // Google Q5: 1080p only at 50 Hz, 4K with 24 and 60 Hz.
    private val q5 = listOf(
        mode(1, 1920, 1080, 50f),
        mode(2, 3840, 2160, 23.976f),
        mode(3, 3840, 2160, 24.000002f),
        mode(4, 3840, 2160, 60.000004f),
        mode(5, 1280, 720, 50f),
        mode(6, 1280, 720, 60.000004f)
    )

    // Fire TV Stick 4K Max mode table.
    private val fire = listOf(
        mode(1, 1920, 1080, 60.000004f),
        mode(2, 1920, 1080, 59.94f),
        mode(3, 3840, 2160, 59.94f),
        mode(4, 1280, 720, 59.94f),
        mode(5, 3840, 2160, 50f),
        mode(6, 3840, 2160, 60.000004f),
        mode(7, 3840, 2160, 30.000002f),
        mode(8, 3840, 2160, 29.97f),
        mode(9, 3840, 2160, 25f),
        mode(10, 3840, 2160, 24.000002f),
        mode(11, 3840, 2160, 23.976f),
        mode(12, 1920, 1080, 50f),
        mode(13, 1920, 1080, 29.97f),
        mode(14, 1920, 1080, 23.976f),
        mode(15, 1920, 1080, 24.000002f),
        mode(16, 1920, 1080, 25f),
        mode(17, 1920, 1080, 30.000002f),
        mode(18, 1280, 720, 50f),
        mode(19, 1280, 720, 60.000004f),
        mode(20, 720, 576, 50f),
        mode(21, 720, 480, 60.000004f)
    )

    // Ugoos AM9 Pro mode table.
    private val am9 = listOf(
        mode(1, 1920, 1080, 119.88013f),
        mode(2, 1920, 1080, 120.00001f),
        mode(3, 3840, 2160, 59.94006f),
        mode(4, 3840, 2160, 60.000004f),
        mode(5, 3840, 2160, 50f),
        mode(6, 3840, 2160, 29.97003f),
        mode(7, 3840, 2160, 30.000002f),
        mode(8, 3840, 2160, 25f),
        mode(9, 3840, 2160, 23.976025f),
        mode(10, 3840, 2160, 24.000002f),
        mode(11, 1920, 1080, 100f),
        mode(12, 1920, 1080, 59.94006f),
        mode(13, 1920, 1080, 60.000004f),
        mode(14, 1920, 1080, 50f),
        mode(15, 1920, 1080, 29.97003f),
        mode(16, 1920, 1080, 30.000002f),
        mode(17, 1920, 1080, 25f),
        mode(18, 1920, 1080, 23.976025f),
        mode(19, 1920, 1080, 24.000002f),
        mode(20, 1280, 720, 59.94006f),
        mode(21, 1280, 720, 60.000004f),
        mode(22, 1280, 720, 50f)
    )

    @Test
    fun `q5 film goes from 1080p50 to 4K at the film rate`() {
        assertEquals(2, pick(q5, 1, film, 1920, 1080, sdrOn))
        assertEquals(3, pick(q5, 1, 24f, 1920, 1080, sdrOn))
    }

    @Test
    fun `q5 stays at 1080p50 with the setting off`() {
        assertNull(pick(q5, 1, film, 1920, 1080, OtherSizes.OFF))
    }

    @Test
    fun `q5 25 fps keeps 1080p50`() {
        assertNull(pick(q5, 1, 25f, 1920, 1080, sdrOn))
    }

    @Test
    fun `a low ram box never goes up a size`() {
        assertNull(pick(q5, 1, film, 1920, 1080, sdrOn.copy(lowRam = true)))
    }

    @Test
    fun `a low ram box may still come down to the video size`() {
        val box = listOf(mode(1, 3840, 2160, 50f), mode(2, 1920, 1080, film), mode(3, 1920, 1080, 50f))
        assertEquals(2, pick(box, 1, film, 1920, 1080, sdrOn.copy(lowRam = true)))
    }

    @Test
    fun `never below the video`() {
        val box = listOf(mode(1, 3840, 2160, 50f), mode(2, 1920, 1080, film))
        assertNull(pick(box, 1, film, 3840, 2160, sdrOn))
        val only720 = listOf(mode(1, 1920, 1080, 50f), mode(2, 1280, 720, film))
        assertNull(pick(only720, 1, film, 1920, 1080, sdrOn))
    }

    @Test
    fun `an unknown video size never goes below the usual size`() {
        val only720 = listOf(mode(1, 1920, 1080, 50f), mode(2, 1280, 720, film), mode(3, 3840, 2160, film))
        assertEquals(3, pick(only720, 1, film, null, null, sdrOn))
    }

    @Test
    fun `a 720p or sd film may use 720p but never below 720p`() {
        val box = listOf(mode(1, 1920, 1080, 50f), mode(2, 1280, 720, film), mode(3, 960, 540, 24f))
        assertEquals(2, pick(box, 1, film, 1280, 720, sdrOn))
        assertEquals(2, pick(box, 1, film, 640, 480, sdrOn))
        val small = listOf(mode(1, 1920, 1080, 50f), mode(3, 960, 540, film))
        assertNull(pick(small, 1, film, 640, 480, sdrOn))
    }

    @Test
    fun `only the same screen shape`() {
        val dci = listOf(mode(1, 1920, 1080, 50f), mode(2, 4096, 2160, film))
        assertNull(pick(dci, 1, film, 1920, 1080, sdrOn))
    }

    @Test
    fun `the nearest size wins`() {
        val box = listOf(
            mode(1, 1920, 1080, 50f), mode(2, 3840, 2160, film), mode(3, 2560, 1440, film), mode(4, 1280, 720, film)
        )
        assertEquals(3, pick(box, 1, film, 1920, 1080, sdrOn))
        assertEquals(4, pick(box, 1, film, 1280, 720, sdrOn))
    }

    @Test
    fun `pulldown never justifies another size`() {
        val box = listOf(mode(1, 1920, 1080, 50f), mode(2, 3840, 2160, 60f), mode(3, 3840, 2160, 59.94f))
        assertNull(pick(box, 1, film, 1920, 1080, sdrOn))
    }

    @Test
    fun `a clean multiple at another size beats one rate here`() {
        val box = listOf(mode(1, 1920, 1080, 50f), mode(2, 3840, 2160, 60f), mode(3, 3840, 2160, 120f))
        assertEquals(3, pick(box, 1, 24f, 1920, 1080, sdrOn))
    }

    @Test
    fun `an inexact multiple does not beat exact pulldown here`() {
        val box = listOf(mode(1, 1920, 1080, 50f), mode(2, 1920, 1080, 59.94f), mode(3, 3840, 2160, 120f))
        assertEquals(2, pick(box, 1, film, 1920, 1080, sdrOn))
    }

    @Test
    fun `a clean multiple here keeps the usual size`() {
        val box = listOf(mode(1, 1920, 1080, 50f), mode(2, 1920, 1080, 120f), mode(3, 3840, 2160, 24f))
        assertEquals(2, pick(box, 1, 24f, 1920, 1080, sdrOn))
    }

    @Test
    fun `pulldown here gives way to the exact rate at another size`() {
        val box = listOf(mode(1, 1920, 1080, 50f), mode(2, 1920, 1080, 59.94f), mode(3, 3840, 2160, film))
        assertEquals(3, pick(box, 1, film, 1920, 1080, sdrOn))
    }

    @Test
    fun `fire and am9 offer every rate so nothing changes size`() {
        assertEquals(14, pick(fire, 12, film, 1920, 1080, sdrOn))
        assertEquals(18, pick(am9, 14, film, 1920, 1080, sdrOn))
        assertEquals(9, pick(am9, 3, film, 3840, 2160, sdrOn))
    }

    @Test
    fun `fire with the single rate test goes to 4K`() {
        val test = sdrOn.copy(pretendSingleRate = true)
        assertEquals(11, pick(fire, 12, film, 1920, 1080, test))
        assertEquals(10, pick(fire, 12, 24f, 1920, 1080, test))
        assertEquals(11, pick(fire, 12, film, 1280, 720, test))
        assertNull(pick(fire, 12, 25f, 1920, 1080, test))
    }

    @Test
    fun `am9 with the single rate test`() {
        val test = sdrOn.copy(pretendSingleRate = true)
        assertEquals(9, pick(am9, 14, film, 1920, 1080, test))
        assertEquals(18, pick(am9, 3, film, 1920, 1080, test))
        assertNull(pick(am9, 3, film, 3840, 2160, test))
    }

    @Test
    fun `the single rate test does nothing with the setting off`() {
        assertEquals(14, pick(fire, 12, film, 1920, 1080, OtherSizes(pretendSingleRate = true)))
    }

    @Test
    fun `resolution matching ignores the setting`() {
        val id = FrameRateUtils.selectDisplayMode(
            q5, q5[0], film, 1920, 1080, resolutionMatchingEnabled = true, otherSizes = sdrOn
        )?.modeId
        assertEquals(2, id)
    }

    @Test
    fun `hdr and dolby vision stay at the usual size before android 14`() {
        assertNull(pick(q5, 1, film, 1920, 1080, sdrOn.copy(dynamicRange = FilmDynamicRange.HDR10)))
        assertNull(pick(q5, 1, film, 1920, 1080, sdrOn.copy(dynamicRange = FilmDynamicRange.DOLBY_VISION)))
        assertNull(pick(q5, 1, film, 1920, 1080, sdrOn.copy(dynamicRange = FilmDynamicRange.UNKNOWN)))
    }

    @Test
    fun `android 14 keeps the film's hdr type`() {
        val hdr = listOf(2, 3)
        val box = listOf(
            mode(1, 1920, 1080, 50f, listOf(1, 2, 3)),
            mode(2, 3840, 2160, film, hdr),
            mode(3, 3840, 2160, 60f, hdr)
        )
        assertEquals(2, pick(box, 1, film, 1920, 1080, sdrOn.copy(dynamicRange = FilmDynamicRange.HDR10)))
        assertEquals(2, pick(box, 1, film, 1920, 1080, sdrOn.copy(dynamicRange = FilmDynamicRange.HLG)))
        assertNull(pick(box, 1, film, 1920, 1080, sdrOn.copy(dynamicRange = FilmDynamicRange.DOLBY_VISION)))
        assertNull(pick(box, 1, film, 1920, 1080, sdrOn.copy(dynamicRange = FilmDynamicRange.UNKNOWN)))
        val dv = box.map { it.copy(hdrTypes = listOf(1, 2, 3)) }
        assertEquals(2, pick(dv, 1, film, 1920, 1080, sdrOn.copy(dynamicRange = FilmDynamicRange.DOLBY_VISION)))
        assertEquals(2, pick(dv, 1, film, 1920, 1080, sdrOn.copy(dynamicRange = FilmDynamicRange.UNKNOWN)))
    }

    @Test
    fun `an unknown range waits for the track before android 14`() {
        val plan = plan(q5, q5[0], film, OtherSizes(enabled = true))
        assertNull(plan.choice)
        assertTrue(plan.waitsForDynamicRange)
        val sdr = plan(q5, q5[0], film, sdrOn)
        assertTrue(sdr.changesSize)
        assertFalse(sdr.waitsForDynamicRange)
    }

    @Test
    fun `an unknown range waits for the track on android 14 too`() {
        val box = listOf(
            mode(1, 1920, 1080, 50f, listOf(1, 2, 3)),
            mode(2, 3840, 2160, film, listOf(2, 3))
        )
        val plan = plan(box, box[0], film, OtherSizes(enabled = true))
        assertNull(plan.choice)
        assertTrue(plan.waitsForDynamicRange)
    }

    @Test
    fun `a next episode plans from the usual size`() {
        val at4k = q5[1]
        val home = q5[0]
        val id = { fps: Float ->
            FrameRateUtils.selectDisplayMode(q5, at4k, fps, 1920, 1080, false, otherSizes = sdrOn, homeMode = home)?.modeId
        }
        assertEquals(2, id(film))
        assertEquals(1, id(25f))
        assertEquals(3, id(24f))
    }

    @Test
    fun `23_976 or 24 follows the other size`() {
        val box = listOf(mode(1, 1920, 1080, 50f), mode(2, 3840, 2160, film), mode(3, 3840, 2160, 24f))
        val refined = { others: OtherSizes ->
            FrameRateUtils.refineFrameRateForModes(box, box[0], 24f, true, 1920, 1080, false, others)
        }
        assertEquals(24f, refined(OtherSizes.OFF), 0.0001f)
        assertEquals(film, refined(sdrOn), 0.0001f)
    }

    @Test
    fun `the film's range survives the cache file`() {
        val hdr = FrameRateDetection(film, film, 3840, 2160, dynamicRange = FilmDynamicRange.HDR10)
        val both = FrameRateDetection(29.97f, 29.97f, 1920, 1080, interlaced = true, dynamicRange = FilmDynamicRange.SDR)
        assertEquals(Triple("a", 1L, hdr), FrameRateUtils.parsePersistedLine(FrameRateUtils.persistedLine("a", 1L, hdr)))
        assertEquals(Triple("b", 2L, both), FrameRateUtils.parsePersistedLine(FrameRateUtils.persistedLine("b", 2L, both)))
        assertEquals(8, FrameRateUtils.persistedLine("a", 1L, hdr).split('|').size)
        assertEquals(FilmDynamicRange.UNKNOWN, FrameRateUtils.parsePersistedLine("x|1|24.0|24.0||||NEW")?.third?.dynamicRange)
    }

    @Test
    fun `a later probe without the range keeps the saved one`() {
        val saved = FrameRateDetection(film, film, dynamicRange = FilmDynamicRange.DOLBY_VISION)
        val probe = FrameRateDetection(film, film)
        assertEquals(FilmDynamicRange.DOLBY_VISION, FrameRateUtils.keepInterlaced(saved, probe).dynamicRange)
    }

    @Test
    fun `the film's range from its track`() {
        val hevc = MimeTypes.VIDEO_H265
        assertEquals(FilmDynamicRange.HDR10, filmDynamicRange(hevc, "hvc1.2.4.L153.B0", C.COLOR_TRANSFER_ST2084))
        assertEquals(FilmDynamicRange.HLG, filmDynamicRange(hevc, null, C.COLOR_TRANSFER_HLG))
        assertEquals(FilmDynamicRange.DOLBY_VISION, filmDynamicRange(MimeTypes.VIDEO_DOLBY_VISION, null, Format.NO_VALUE))
        assertEquals(FilmDynamicRange.DOLBY_VISION, filmDynamicRange(hevc, "dvh1.08.06", C.COLOR_TRANSFER_ST2084))
        assertEquals(FilmDynamicRange.DOLBY_VISION, filmDynamicRange(hevc, "hvc1.2.4.L153.B0, dvh1.08.06", C.COLOR_TRANSFER_HLG))
        assertEquals(FilmDynamicRange.DOLBY_VISION, filmDynamicRange(MimeTypes.VIDEO_AV1, "dav1.10.09", C.COLOR_TRANSFER_ST2084))
        assertEquals(FilmDynamicRange.SDR, filmDynamicRange(hevc, null, C.COLOR_TRANSFER_SDR))
        assertEquals(FilmDynamicRange.SDR, filmDynamicRange(MimeTypes.VIDEO_H264, "avc1.640028", Format.NO_VALUE))
        assertEquals(FilmDynamicRange.UNKNOWN, filmDynamicRange(hevc, null, Format.NO_VALUE))
    }

    @Test
    fun `the setting shows only where it can do something`() {
        val on = PlayerSettings(frameRateMatchingMode = FrameRateMatchingMode.START)
        val twoSizes = DisplayCapabilities.Snapshot(true, true, emptyList(), 1, true)
        assertTrue(otherSizesRowShown(on, twoSizes))
        assertFalse(otherSizesRowShown(on.copy(frameRateMatchingMode = FrameRateMatchingMode.OFF), twoSizes))
        assertFalse(otherSizesRowShown(on.copy(resolutionMatchingEnabled = true), twoSizes))
        assertFalse(otherSizesRowShown(on, twoSizes.copy(supportsResolutionSwitching = false)))
        assertFalse(otherSizesRowShown(on, DisplayCapabilities.Snapshot.Unknown))
    }

    private fun mode(id: Int, width: Int, height: Int, refreshRate: Float, hdrTypes: List<Int>? = null) =
        DisplayModeSpec(modeId = id, width = width, height = height, refreshRate = refreshRate, hdrTypes = hdrTypes)

    /** The mode the planner picks; null when it leaves the display alone. */
    private fun pick(
        modes: List<DisplayModeSpec>,
        activeId: Int,
        frameRate: Float,
        videoWidth: Int?,
        videoHeight: Int?,
        otherSizes: OtherSizes
    ): Int? {
        val active = modes.first { it.modeId == activeId }
        return FrameRateUtils.selectDisplayMode(
            modes, active, frameRate, videoWidth, videoHeight, resolutionMatchingEnabled = false, otherSizes = otherSizes
        )?.modeId
    }

    private fun plan(modes: List<DisplayModeSpec>, active: DisplayModeSpec, frameRate: Float, otherSizes: OtherSizes) =
        FrameRateUtils.planDisplayMode(
            modes = modes,
            activeMode = active,
            frameRate = frameRate,
            videoWidth = 1920,
            videoHeight = 1080,
            resolutionMatchingEnabled = false,
            allowSeamlessSwitch = false,
            interlaced = false,
            quiet = true,
            otherSizes = otherSizes
        )
}
