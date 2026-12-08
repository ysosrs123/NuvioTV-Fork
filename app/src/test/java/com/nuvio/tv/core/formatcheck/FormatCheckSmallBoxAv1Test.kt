package com.nuvio.tv.core.formatcheck

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatCheckSmallBoxAv1Test {
    private val mb = 1024L * 1024L
    private val hisense = Av1BoxFacts(totalMem = 907 * mb, lowRamDevice = true, hardwareAv1 = false)
    private fun settings(box: Av1BoxFacts?) = FormatCheckSettings(av1Box = box)

    @Test
    fun `left out are the AV1 clips dav1d does not take, 10-bit or above 1080p`() {
        val av1 = FormatCheckCatalog.clips.filter { FormatFamily.AV1 in it.families }.map { it.id }.toSet()
        assertEquals(av1 - "fc24", FormatCheckSmallBoxAv1.clipIds)
        FormatCheckSmallBoxAv1.clipIds.forEach { assertTrue(it, FormatCheckCatalog.byId(it) != null) }
    }

    @Test
    fun `a 1 GB box without hardware AV1 skips those clips and nothing else`() {
        val skipped = FormatCheckCatalog.clips.filter { FormatCheckSmallBoxAv1.skips(it, settings(hisense)) }.map { it.id }
        assertEquals(FormatCheckSmallBoxAv1.clipIds, skipped.toSet())
        assertFalse(FormatCheckSmallBoxAv1.skips(FormatCheckCatalog.byId("fc24")!!, settings(hisense)))
        assertFalse(FormatCheckSmallBoxAv1.skips(FormatCheckCatalog.byId("fc23")!!, settings(hisense)))
    }

    @Test
    fun `small box rule follows total memory or the low RAM flag`() {
        assertTrue(FormatCheckSmallBoxAv1.applies(Av1BoxFacts(1_100 * mb, lowRamDevice = false, hardwareAv1 = false)))
        assertTrue(FormatCheckSmallBoxAv1.applies(Av1BoxFacts(2_048 * mb, lowRamDevice = true, hardwareAv1 = false)))
        assertTrue(FormatCheckSmallBoxAv1.applies(Av1BoxFacts(0L, lowRamDevice = true, hardwareAv1 = false)))
        assertFalse(FormatCheckSmallBoxAv1.applies(Av1BoxFacts(1_536 * mb, lowRamDevice = false, hardwareAv1 = false)))
        assertFalse(FormatCheckSmallBoxAv1.applies(Av1BoxFacts(0L, lowRamDevice = false, hardwareAv1 = false)))
    }

    @Test
    fun `a box with a hardware AV1 decoder or unknown facts tests every clip`() {
        assertFalse(FormatCheckSmallBoxAv1.applies(hisense.copy(hardwareAv1 = true)))
        assertFalse(FormatCheckSmallBoxAv1.applies(null))
        assertFalse(FormatCheckCatalog.clips.any { FormatCheckSmallBoxAv1.skips(it, settings(null)) })
        assertFalse(FormatCheckCatalog.clips.any { FormatCheckSmallBoxAv1.skips(it, settings(hisense.copy(hardwareAv1 = true))) })
    }

    @Test
    fun `a skipped clip is not tested, shows its own reason and is not offered again`() {
        val result = FormatCheckSmallBoxAv1.result("fc25")
        assertEquals(FormatVerdict.NOT_TESTED, result.verdict)
        assertEquals(listOf(FormatSettingNote.AV1_LOW_MEMORY), result.settingNotes)
        assertTrue(FormatCheckVerdicts.replacesReason(FormatSettingNote.AV1_LOW_MEMORY))
        val others = listOf(ClipResult("fc29", FormatVerdict.FAILED), ClipResult("fc28", FormatVerdict.NOT_TESTED))
        assertEquals(setOf("fc29", "fc28"), FormatCheckRetest.clipsToRetest(others + result))
        assertTrue(FormatCheckSuggestions.from(listOf(result)).isEmpty())
    }

    @Test
    fun `the skip survives a save and reload`() {
        val saved = SavedFormatCheck(1L, withTvAnswers = false, audioRouteKey = null, results = listOf(FormatCheckSmallBoxAv1.result("fc27")))
        val back = FormatCheckStore.decodeResults(FormatCheckStore.encodeResults(saved))
        assertEquals(saved.results, back?.results)
    }

    @Test
    fun `log line names the clip, the reason and the box facts`() {
        assertEquals(
            "fc_skipped clip=fc25 reason=av1_low_memory ramMb=907 lowRam=true hwAv1=false",
            FormatCheckSmallBoxAv1.line("fc25", hisense)
        )
    }
}
