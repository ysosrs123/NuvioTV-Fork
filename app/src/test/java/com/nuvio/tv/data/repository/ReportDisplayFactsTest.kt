package com.nuvio.tv.data.repository

import com.nuvio.tv.core.player.AfrRequest
import com.nuvio.tv.data.remote.dto.PlaybackIssueDisplayDto
import com.squareup.moshi.Moshi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportDisplayFactsTest {
    @Test fun `same rate is matched`() {
        assertEquals("matched", cadenceLabel(23.976f, 23.976f))
        assertEquals("matched", cadenceLabel(24f, 24f))
        assertEquals("matched", cadenceLabel(50f, 50f))
    }

    @Test fun `24p on a 60 Hz screen is 3-2 pulldown`() {
        assertEquals("3:2 pulldown (24p on 60 Hz)", cadenceLabel(24f, 60f))
        assertEquals("3:2 pulldown (23.976p on 59.94 Hz)", cadenceLabel(23.976f, 59.94f))
        assertEquals("3:2 pulldown (23.976p on 60 Hz)", cadenceLabel(23.976f, 60f))
    }

    @Test fun `whole multiples are even`() {
        assertEquals("even multiple x2 (25p on 50 Hz)", cadenceLabel(25f, 50f))
        assertEquals("even multiple x2 (30p on 60 Hz)", cadenceLabel(30f, 60f))
    }

    @Test fun `near match says how often a frame slips`() {
        assertEquals("near match, one frame repeated or dropped every 42 s (23.976p on 24 Hz)", cadenceLabel(23.976f, 24f))
        assertEquals("near match, one frame repeated or dropped every 33 s (29.97p on 60 Hz)", cadenceLabel(29.97f, 60f))
    }

    @Test fun `other pairs are uneven`() {
        assertEquals("uneven (25p on 60 Hz)", cadenceLabel(25f, 60f))
        assertEquals("uneven (24p on 50 Hz)", cadenceLabel(24f, 50f))
    }

    @Test fun `missing rates are unknown`() {
        assertEquals("unknown", cadenceLabel(null, 60f))
        assertEquals("unknown", cadenceLabel(24f, null))
        assertEquals("unknown", cadenceLabel(0f, 60f))
    }

    @Test fun `system match values and hdr names`() {
        assertEquals("never", systemMatchLabel(0))
        assertEquals("seamless only", systemMatchLabel(1))
        assertEquals("always", systemMatchLabel(2))
        assertEquals("unknown", systemMatchLabel(-1))
        assertEquals("unknown", systemMatchLabel(null))
        assertEquals(listOf("DolbyVision", "HDR10", "HLG", "HDR10+"), listOf(1, 2, 3, 4).map(::hdrTypeName))
    }

    @Test fun `display facts reach the report json`() {
        val dto = PlaybackIssueDisplayDto(
            refreshHz = 60f, width = 3840, height = 2160, refreshRatesAtThisSize = listOf(23.976f, 24f, 50f, 60f),
            hdrTypes = listOf("HDR10"), systemMatchFrameRate = "never", arcFrameRateMatching = "OFF",
            filmFps = 23.976f, cadence = cadenceLabel(23.976f, 60f)
        )
        val json = Moshi.Builder().build().adapter(PlaybackIssueDisplayDto::class.java).toJson(dto)
        assertTrue(json, json.contains("\"refreshHz\":60.0"))
        assertTrue(json, json.contains("\"systemMatchFrameRate\":\"never\""))
        assertTrue(json, json.contains("\"arcFrameRateMatching\":\"OFF\""))
        assertTrue(json, json.contains("\"cadence\":\"3:2 pulldown (23.976p on 60 Hz)\""))
    }

    @Test fun `all modes are listed largest first with the active one marked`() {
        val modes = listOf(
            DisplayModeFact(1, 1920, 1080, 50f),
            DisplayModeFact(2, 1280, 720, 60f),
            DisplayModeFact(3, 3840, 2160, 23.976025f),
            DisplayModeFact(4, 1920, 1080, 60f),
            DisplayModeFact(5, 3840, 2160, 24f),
            DisplayModeFact(6, 1920, 1080, 59.94006f)
        )
        assertEquals(
            listOf(
                "3840x2160 23.976Hz", "3840x2160 24Hz", "1920x1080 50Hz*", "1920x1080 59.94Hz", "1920x1080 60Hz", "1280x720 60Hz"
            ),
            displayModeLabels(modes, activeModeId = 1)
        )
    }

    @Test fun `duplicate modes collapse and an unknown active id marks nothing`() {
        val modes = listOf(DisplayModeFact(1, 1920, 1080, 50f), DisplayModeFact(2, 1920, 1080, 50f))
        assertEquals(listOf("1920x1080 50Hz*"), displayModeLabels(modes, activeModeId = 2))
        assertEquals(listOf("1920x1080 50Hz"), displayModeLabels(modes, activeModeId = null))
        assertEquals(emptyList<String>(), displayModeLabels(emptyList(), activeModeId = 1))
    }

    @Test fun `the list is capped and still carries the active mode`() {
        val modes = (1..60).map { DisplayModeFact(it, 3840 - it * 16, 2160, 60f) } + DisplayModeFact(99, 640, 480, 50f)
        val labels = displayModeLabels(modes, activeModeId = 99)
        assertEquals(REPORT_DISPLAY_MODE_LIMIT, labels.size)
        assertEquals("640x480 50Hz*", labels.last())
        assertEquals("3824x2160 60Hz", labels.first())
        assertEquals(REPORT_DISPLAY_MODE_LIMIT, displayModeLabels(modes, activeModeId = 1).size)
        assertEquals(3, displayModeLabels(modes, activeModeId = 1, limit = 3).size)
    }

    @Test fun `all modes reach the display json`() {
        val dto = PlaybackIssueDisplayDto(
            modeId = 1, refreshHz = 50f, width = 1920, height = 1080, refreshRatesAtThisSize = listOf(50f),
            allModes = listOf("3840x2160 24Hz", "1920x1080 50Hz*"), modeCount = 2
        )
        val json = Moshi.Builder().build().adapter(PlaybackIssueDisplayDto::class.java).toJson(dto)
        assertTrue(json, json.contains("\"refreshRatesAtThisSize\":[50.0],\"allModes\":[\"3840x2160 24Hz\",\"1920x1080 50Hz*\"],\"modeCount\":2"))
    }

    private fun request(result: String = AfrRequest.REACHED) = AfrRequest(
        modeId = 5, refreshHz = 23.976f, width = 3840, height = 2160, videoFps = 23.976025f, fromModeId = 1, result = result
    )

    @Test fun `no frame rate request means no target`() {
        assertNull(afrTarget(null, 1, 60f))
    }

    @Test fun `the screen on the asked mode is on target`() {
        val target = afrTarget(request(), 5, 23.976f)!!
        assertEquals(5, target.modeId)
        assertEquals(23.976f, target.refreshHz)
        assertEquals(1, target.fromModeId)
        assertEquals("reached", target.result)
        assertEquals(true, target.displayOnTarget)
    }

    @Test fun `the screen still on the old mode is off target`() {
        assertEquals(false, afrTarget(request(AfrRequest.ASKED), 1, 60f)!!.displayOnTarget)
        assertEquals(false, afrTarget(request(), 9, 60f)!!.displayOnTarget)
    }

    @Test fun `another mode id at the asked rate counts as on target`() {
        assertEquals(true, afrTarget(request(), 7, 23.976f)!!.displayOnTarget)
    }

    @Test fun `a kept mode is on target only while the screen stays there`() {
        val kept = AfrRequest(1, 60f, 1920, 1080, 30f, 1, AfrRequest.KEPT)
        assertEquals(true, afrTarget(kept, 1, 60f)!!.displayOnTarget)
        assertFalse(afrTarget(kept, 2, 50f)!!.displayOnTarget!!)
    }

    @Test fun `an unreadable screen mode leaves the answer open`() {
        assertNull(afrTarget(request(), null, null)!!.displayOnTarget)
    }

    @Test fun `mode id and target reach the display json`() {
        val dto = PlaybackIssueDisplayDto(
            modeId = 1, refreshHz = 60f, width = 3840, height = 2160, hdrTypes = listOf("HDR10"),
            arcFrameRateMatching = "START_STOP", filmFps = 23.976f, arcTarget = afrTarget(request(AfrRequest.TIMED_OUT), 1, 60f)
        )
        val json = Moshi.Builder().build().adapter(PlaybackIssueDisplayDto::class.java).toJson(dto)
        assertTrue(json, json.startsWith("{\"modeId\":1,\"refreshHz\":60.0"))
        assertTrue(json, json.contains("\"arcTarget\":{\"modeId\":5,\"refreshHz\":23.976"))
        assertTrue(json, json.contains("\"result\":\"timed_out\",\"displayOnTarget\":false"))
    }
}
