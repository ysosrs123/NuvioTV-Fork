package com.nuvio.tv.core.formatcheck

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatCheckOneGbBoxTest {
    private val mb = 1024L * 1024L
    private val teslaTv = Av1BoxFacts(totalMem = 930 * mb, lowRamDevice = true, hardwareAv1 = true)
    private val twoGb = Av1BoxFacts(totalMem = 2_048 * mb, lowRamDevice = false, hardwareAv1 = true)
    private fun settings(box: Av1BoxFacts?) = FormatCheckSettings(av1Box = box)

    @Test
    fun `a 1 GB box leaves out every 4K clip, even with hardware AV1`() {
        val skipped = FormatCheckCatalog.clips.filter { FormatCheckOneGbBox.skips(it, settings(teslaTv)) }.map { it.id }.toSet()
        val fourK = FormatCheckCatalog.clips.filter { it.label.contains("4K") }.map { it.id }.toSet()
        assertEquals(fourK, skipped)
        assertTrue("fc26" in skipped && "fc22" in skipped && "fc07" in skipped)
        assertFalse(FormatCheckOneGbBox.skips(FormatCheckCatalog.byId("fc13")!!, settings(teslaTv)))
    }

    @Test
    fun `bigger boxes and unknown facts test every clip and keep the MPV fallback`() {
        assertFalse(FormatCheckOneGbBox.applies(twoGb))
        assertFalse(FormatCheckOneGbBox.applies(null))
        assertTrue(FormatCheckCatalog.clips.none { FormatCheckOneGbBox.skips(it, settings(twoGb)) })
    }

    @Test
    fun `a clip labelled 2160p counts as 4K`() {
        assertTrue(FormatCheckOneGbBox.is4K(FormatClip("x", "x.mkv", "HEVC 2160p", FormatGroup.VIDEO)))
        assertFalse(FormatCheckOneGbBox.is4K(FormatClip("y", "y.mkv", "HEVC 1080p", FormatGroup.VIDEO)))
    }

    @Test
    fun `the rule follows total memory or the low RAM flag`() {
        assertTrue(FormatCheckOneGbBox.applies(Av1BoxFacts(1_100 * mb, lowRamDevice = false, hardwareAv1 = true)))
        assertTrue(FormatCheckOneGbBox.applies(Av1BoxFacts(2_048 * mb, lowRamDevice = true, hardwareAv1 = true)))
    }

    @Test
    fun `a blocked MPV switch is kept on the clip and cleared when the run ends`() {
        FormatCheckSession.setActive(true)
        try {
            FormatCheckSession.beginClip()
            FormatCheckSession.mpvFallbackBlocked = true
            FormatCheckSession.onMpvFallbackBlocked()
            assertTrue(FormatCheckSession.observation.value.mpvSkippedLowMemory)
        } finally {
            FormatCheckSession.setActive(false)
        }
        assertFalse(FormatCheckSession.mpvFallbackBlocked)
    }
}
