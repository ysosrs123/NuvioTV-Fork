package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.formatcheck.ClipResult
import com.nuvio.tv.core.formatcheck.FormatVerdict
import com.nuvio.tv.core.formatcheck.SavedFormatCheck
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.StreamChoiceSettings
import com.nuvio.tv.domain.model.DebridStreamPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceFactsBuilderTest {
    private val hdrTv = ScreenFacts(known = true, dolbyVision = false, hdr10 = true, hdr10Plus = true, hlg = true)
    private val dvTv = hdrTv.copy(dolbyVision = true)

    private fun check(vararg results: Pair<String, FormatVerdict>) =
        SavedFormatCheck(1_000L, false, null, results.map { ClipResult(it.first, it.second) })

    @Test
    fun `a codec fails only when every clip failed`() {
        val facts = DeviceFactsBuilder.build(
            check("fc24" to FormatVerdict.FAILED, "fc25" to FormatVerdict.FAILED, "fc26" to FormatVerdict.FAILED,
                "fc27" to FormatVerdict.FAILED, "fc05" to FormatVerdict.FAILED, "fc06" to FormatVerdict.FAILED,
                "fc10" to FormatVerdict.FAILED, "fc11" to FormatVerdict.FAILED,
                "fc22" to FormatVerdict.PLAYED, "fc23" to FormatVerdict.FAILED),
            hdrTv, null, null, lowMemory = false, capturedAtMs = null
        )
        assertEquals(CodecVerdict.FAILS, facts.verdict(VideoCodec.AV1))
        assertEquals(CodecVerdict.PLAYS, facts.verdict(VideoCodec.HEVC))
        assertEquals(CodecVerdict.NOT_CHECKED, facts.verdict(VideoCodec.VP9))
    }

    @Test
    fun `slow only when nothing played cleanly, and 4K H264 never marks H264`() {
        val facts = DeviceFactsBuilder.build(
            check("fc20" to FormatVerdict.PLAYED_SLOW, "fc17" to FormatVerdict.FAILED, "fc18" to FormatVerdict.FAILED,
                "fc13" to FormatVerdict.PLAYED, "fc29" to FormatVerdict.PLAYED_MPV),
            hdrTv, null, null, lowMemory = false, capturedAtMs = null
        )
        assertEquals(CodecVerdict.SLOW, facts.hi10p)
        assertEquals(CodecVerdict.PLAYS, facts.verdict(VideoCodec.AVC))
        assertEquals(CodecVerdict.SLOW, facts.verdict(VideoCodec.VC1))
    }

    @Test
    fun `skipped clips count as not checked`() {
        val facts = DeviceFactsBuilder.build(check("fc26" to FormatVerdict.NOT_TESTED), hdrTv, null, null, false, null)
        assertEquals(CodecVerdict.NOT_CHECKED, facts.verdict(VideoCodec.AV1))
    }

    @Test
    fun `hdr follows the screen, and an unknown screen hides nothing`() {
        val noDv = DeviceFactsBuilder.build(null, hdrTv, null, null, false, 5L)
        assertEquals(setOf(HdrFormat.HDR10, HdrFormat.HDR10_PLUS, HdrFormat.HLG), noDv.hdr)
        assertTrue(noDv.dolbyVisionPlaysAsHdr10)
        val dv = DeviceFactsBuilder.build(null, dvTv, null, null, false, 5L)
        assertTrue(HdrFormat.DV_HDR10 in dv.hdr && HdrFormat.DV_ONLY in dv.hdr)
        val dvNoP5 = DeviceFactsBuilder.build(check("fc01" to FormatVerdict.FAILED), dvTv, null, null, false, 5L)
        assertFalse(HdrFormat.DV_ONLY in dvNoP5.hdr)
        val unknown = DeviceFactsBuilder.build(null, ScreenFacts.UNKNOWN, null, null, false, null)
        assertTrue(HdrFormat.DV_ONLY in unknown.hdr)
        assertFalse(unknown.known)
    }

    @Test
    fun `passthrough from the output report, none over bluetooth`() {
        val receiver = DeviceFactsBuilder.build(null, hdrTv, SoundFacts(dd = true, ddp = true, trueHd = true, dts = true, dtsHd = true, maxChannels = 8), null, false, 1L)
        assertTrue(receiver.passthrough.containsAll(setOf(AudioFormat.TRUEHD, AudioFormat.ATMOS, AudioFormat.DTS_HD_MA, AudioFormat.DTS_X)))
        assertEquals(8, receiver.outputChannels)
        val headphones = DeviceFactsBuilder.build(null, hdrTv, SoundFacts(dd = true, maxChannels = 8, bluetooth = true), null, false, 1L)
        assertTrue(headphones.passthrough.isEmpty())
        assertEquals(2, headphones.outputChannels)
    }

    @Test
    fun `older Android falls back to what the Format check sent as is`() {
        val saved = SavedFormatCheck(1L, false, null, listOf(ClipResult("fc47", FormatVerdict.PLAYED, passthrough = true)))
        val facts = DeviceFactsBuilder.build(saved, hdrTv, SoundFacts(), null, false, null)
        assertEquals(setOf(AudioFormat.DDP, AudioFormat.ATMOS), facts.passthrough)
    }

    @Test
    fun `speed and memory carry through`() {
        val facts = DeviceFactsBuilder.build(null, hdrTv, null, SpeedFacts(95.0, steady = false, atMs = 9L), lowMemory = true, capturedAtMs = 3L)
        assertEquals(95.0, facts.speedMbps!!, 0.0)
        assertFalse(facts.steady)
        assertTrue(facts.lowMemory)
        assertEquals(9L, facts.checkedAtMs)
    }

    @Test
    fun `custom compiles to today's settings exactly`() {
        val prefs = DebridStreamPreferences()
        val rules = StreamRulesCompiler.compile(
            StreamChoiceSettings(style = ViewingStyle.CUSTOM, listSort = ListSort.QUICKEST,
                ownChoices = mapOf(Trait.Hi10p to Choice.NEVER)),
            PlayerSettings(), prefs, DeviceFacts.UNKNOWN
        )
        assertTrue(rules.isCustom)
        assertSame(prefs, rules.legacy)
        assertTrue(rules.choices.isEmpty())
        assertNull(rules.listSort)
        assertNull(rules.sourcePriority)
    }

    @Test
    fun `a style lays the viewer's choices over its presets and drops the Quality rules`() {
        val rules = StreamRulesCompiler.compile(
            StreamChoiceSettings(style = ViewingStyle.LOW_POWER, ownChoices = mapOf(Trait.Hi10p to Choice.DONT_MIND, Trait.Flag(StreamFlag.THREE_D) to Choice.NEVER)),
            PlayerSettings(), DebridStreamPreferences(), DeviceFacts.UNKNOWN
        )
        assertNull(rules.legacy)
        assertEquals(Choice.DONT_MIND, rules.choiceFor(Trait.Hi10p))
        assertEquals(Choice.NEVER, rules.choiceFor(Trait.Flag(StreamFlag.THREE_D)))
        assertEquals(Choice.NEVER, rules.choiceFor(Trait.Source(SourceType.CAM)))
    }

    @Test
    fun `a style carries the trusted settings and custom leaves them at the default`() {
        val choice = StreamChoiceSettings(style = ViewingStyle.HOME_CINEMA, trustedListsOff = setOf(TrustedList.WEB), lowQualityGroups = Choice.NEVER)
        val styled = StreamRulesCompiler.compile(choice, PlayerSettings(), null, DeviceFacts.UNKNOWN)
        assertEquals(TrustedSettings(true, setOf(TrustedList.WEB), Choice.NEVER), styled.trusted)
        val custom = StreamRulesCompiler.compile(choice.copy(style = ViewingStyle.CUSTOM), PlayerSettings(), null, DeviceFacts.UNKNOWN)
        assertEquals(TrustedSettings(), custom.trusted)
    }

    @Test
    fun `undecided style reads as custom`() {
        assertTrue(StreamRulesCompiler.compile(StreamChoiceSettings(), PlayerSettings(), null, DeviceFacts.UNKNOWN).isCustom)
    }
}
