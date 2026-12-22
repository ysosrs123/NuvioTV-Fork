package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.streamrules.StreamRulesFixtures.filmList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatsCompilerTest {

    private fun compile(style: ViewingStyle, formats: FormatsSettings = FormatsSettings()) =
        FormatsCompiler.choices(style, formats)

    @Test
    fun `custom style gets no choices, so today's rules decide`() {
        assertTrue(compile(ViewingStyle.CUSTOM, FormatsSettings(choices = mapOf(Trait.Codec(VideoCodec.VC1) to Choice.NEVER))).isEmpty())
    }

    @Test
    fun `cam, samples and disc images start as Never, and the switch drops that start`() {
        val on = compile(ViewingStyle.RECOMMENDED)
        FormatsCompiler.SAFETY_TRAITS.forEach { assertEquals(Choice.NEVER, on[it]) }
        val offSettings = FormatsSettings().withSafetyNever(false)
        assertFalse(offSettings.safetyNever)
        val off = compile(ViewingStyle.RECOMMENDED, offSettings)
        FormatsCompiler.SAFETY_TRAITS.forEach { assertNull(off[it]) }
        val camBack = FormatChoices.set(FormatLine.CAM.traits, Choice.NEVER, ViewingStyle.RECOMMENDED, offSettings)
        assertFalse(camBack.safetyNever)
        assertEquals(Choice.NEVER, compile(ViewingStyle.RECOMMENDED, camBack)[Trait.Source(SourceType.CAM)])
        assertTrue(offSettings.withSafetyNever(true).safetyNever)
    }

    @Test
    fun `own choices win over the preset, and Don't mind clears a preset choice`() {
        val own = FormatsSettings(choices = mapOf(
            Trait.Source(SourceType.CAM) to Choice.DONT_MIND,
            Trait.Group("FraMeSToR") to Choice.NEVER,
            Trait.Codec(VideoCodec.VC1) to Choice.NEVER
        ))
        val merged = compile(ViewingStyle.HOME_CINEMA, own)
        assertNull(merged[Trait.Source(SourceType.CAM)])
        assertEquals(Choice.NEVER, merged[Trait.Group("FraMeSToR")])
        assertEquals(Choice.NEVER, merged[Trait.Codec(VideoCodec.VC1)])
        assertFalse(merged.containsValue(Choice.DONT_MIND))
    }

    @Test
    fun `recognised aggregators let the add-on decide unless the viewer changed it`() {
        assertTrue(Aggregators.recognises("com.aiostreams.viren070", "AIOStreams", "My streams"))
        assertTrue(Aggregators.recognises("x", "y", "AIOStreams (2)"))
        assertFalse(Aggregators.recognises("com.stremio.torrentio.addon", "Torrentio", "Torrentio"))
        val recognised = listOf("My streams", "MediaFusion")
        assertEquals(
            mapOf("My streams" to AggregatorMode.ADDON_DECIDES, "MediaFusion" to AggregatorMode.ADDON_DECIDES),
            FormatsCompiler.aggregators(recognised, emptyMap())
        )
        val saved = mapOf("My streams" to AggregatorMode.BLEND, "MediaFusion" to AggregatorMode.ARC_DECIDES, "Torrentio" to AggregatorMode.ADDON_DECIDES)
        assertEquals(
            mapOf("My streams" to AggregatorMode.BLEND, "Torrentio" to AggregatorMode.ADDON_DECIDES),
            FormatsCompiler.aggregators(recognised, saved)
        )
        assertEquals(AggregatorMode.ARC_DECIDES, FormatsCompiler.aggregatorMode("Torrentio", false, emptyMap()))
        assertEquals(AggregatorMode.ADDON_DECIDES, FormatsCompiler.aggregatorMode("My streams", true, emptyMap()))
    }

    @Test
    fun `expert patterns and aggregator defaults reach the rules`() {
        val settings = com.nuvio.tv.data.local.StreamChoiceSettings(
            style = ViewingStyle.HOME_CINEMA,
            ownChoices = mapOf(Trait.Pattern("\\bHC\\b") to Choice.NEVER)
        )
        val rules = StreamRulesCompiler.compile(
            settings, com.nuvio.tv.data.local.PlayerSettings(), null, DeviceFacts.UNKNOWN,
            aggregators = FormatsCompiler.aggregators(listOf("AIOStreams"), settings.aggregators)
        )
        assertEquals(Choice.NEVER, rules.choiceFor(Trait.Pattern("\\bHC\\b")))
        assertEquals(AggregatorMode.ADDON_DECIDES, rules.aggregators["AIOStreams"])
    }

    @Test
    fun `a Never set on the Formats page hides the stream in the engine`() {
        val formats = FormatChoices.set(FormatLine.AV1.traits, Choice.NEVER, ViewingStyle.RECOMMENDED, FormatsSettings())
        val rules = StreamRules(style = ViewingStyle.RECOMMENDED, choices = compile(ViewingStyle.RECOMMENDED, formats))
        val list = StreamChoice.rank(filmList(), rules)
        assertTrue(list.shown.none { it.traits.videoCodec == VideoCodec.AV1 })
        assertTrue(list.hidden.any { it.traits.videoCodec == VideoCodec.AV1 && it.tier == Tier.HIDDEN_BY_STYLE })
        assertTrue(list.shown.none { it.traits.source == SourceType.CAM })
    }

    @Test
    fun `stepping a line walks the four choices, and a line this TV plays slowly can't be preferred`() {
        assertEquals(Choice.PREFER, FormatChoices.next(Choice.DONT_MIND))
        assertEquals(Choice.DONT_MIND, FormatChoices.next(Choice.NEVER))
        val slow = DeviceFacts(codecs = mapOf(VideoCodec.VC1 to CodecVerdict.SLOW), checkedAtMs = 1L)
        val verdict = FormatVerdicts.of(FormatLine.VC1, slow)
        assertEquals(TvHandling.LOWER_FOR_TV, verdict.handling)
        assertEquals(Choice.NEVER, FormatChoices.next(Choice.DONT_MIND, verdict.allowed))
        val fails = FormatVerdicts.of(FormatLine.VC1, slow.copy(codecs = mapOf(VideoCodec.VC1 to CodecVerdict.FAILS)))
        assertNull(FormatChoices.next(Choice.DONT_MIND, fails.allowed))
    }

    @Test
    fun `a choice equal to what the style gives is not stored, so style changes still reach it`() {
        val start = FormatsSettings()
        val never = FormatChoices.set(FormatLine.CAM.traits, Choice.NEVER, ViewingStyle.RECOMMENDED, start)
        assertTrue(never.choices.isEmpty())
        val prefer = FormatChoices.set(FormatLine.HEVC.traits, Choice.PREFER, ViewingStyle.RECOMMENDED, start)
        assertEquals(mapOf<Trait, Choice>(Trait.Codec(VideoCodec.HEVC) to Choice.PREFER), prefer.choices)
        val back = FormatChoices.set(FormatLine.HEVC.traits, Choice.DONT_MIND, ViewingStyle.RECOMMENDED, prefer)
        assertTrue(back.choices.isEmpty())
    }

    @Test
    fun `sound lines say whether the format reaches the sound system`() {
        val facts = DeviceFacts(passthrough = setOf(AudioFormat.TRUEHD, AudioFormat.DD), checkedAtMs = 1L)
        assertEquals(DeviceNote.PASSES_THROUGH, FormatVerdicts.of(FormatLine.TRUEHD_ATMOS, facts).note)
        assertEquals(DeviceNote.DECODED, FormatVerdicts.of(FormatLine.DTS, facts).note)
        assertEquals(DeviceNote.NOT_CHECKED, FormatVerdicts.of(FormatLine.DTS, DeviceFacts.UNKNOWN).note)
        assertEquals(DeviceNote.PLAYS_AS_HDR10, FormatVerdicts.of(FormatLine.HDR10_PLUS, facts).note)
    }

    @Test
    fun `Start reads today's three timings and Balanced is today's default`() {
        assertEquals(StartSpeed.BALANCED, StartSpeed.of(3, 60, 45))
        assertEquals(StartSpeed.FAST, StartSpeed.of(1, 20, 30))
        assertNull(StartSpeed.of(5, 60, 45))
        val defaults = com.nuvio.tv.data.local.PlayerSettings()
        assertEquals(
            StartSpeed.BALANCED,
            StartSpeed.of(defaults.streamAutoPlayTimeoutSeconds, defaults.addonStreamTimeoutSeconds, defaults.pluginSearchTimeoutSeconds)
        )
        StartSpeed.entries.forEach {
            assertTrue(it.autoPlaySeconds in com.nuvio.tv.data.local.PlayerSettings.STREAM_AUTOPLAY_TIMEOUT_VALUES)
            assertTrue(it.addonSeconds in com.nuvio.tv.data.local.PlayerSettings.ADDON_STREAM_TIMEOUT_VALUES)
            assertTrue(it.pluginSeconds in com.nuvio.tv.data.local.PlayerSettings.PLUGIN_SEARCH_TIMEOUT_VALUES)
        }
    }
}
