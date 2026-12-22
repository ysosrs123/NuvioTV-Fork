package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.streamrules.StreamRulesFixtures.GB
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.stream
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.domain.model.Stream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamChoiceTrustedTest {
    private val twoHours = 2L * 60 * 60 * 1000
    private val tv = DeviceFacts(
        hdr = setOf(HdrFormat.DV_HDR10, HdrFormat.DV_ONLY, HdrFormat.HDR10),
        passthrough = setOf(AudioFormat.TRUEHD, AudioFormat.ATMOS, AudioFormat.DDP),
        outputChannels = 8, speedMbps = 300.0, checkedAtMs = 1L
    )

    private fun rules(style: ViewingStyle, trusted: TrustedSettings = TrustedSettings(), extra: Map<Trait, Choice> = emptyMap()) =
        StreamRules(style = style, choices = StylePresets.defaultChoices(style) + extra,
            autoPlay = AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM), device = tv, trusted = trusted)

    private fun first(r: StreamRules, streams: List<Stream>, anime: Boolean = false) =
        StreamChoice.rank(streams, r, runtimeMs = twoHours, anime = anime).shown.first()

    private val unknownRemux = stream("Film.2016.2160p.BluRay.REMUX.HEVC.DV.HDR10.TrueHD.Atmos.7.1-NoNameGrp", sizeBytes = 60 * GB)
    private val trustedRemux = stream("Film.2016.2160p.BluRay.REMUX.HEVC.DV.HDR10.TrueHD.Atmos.7.1-FraMeSToR", sizeBytes = 60 * GB)

    @Test
    fun `a top remux group wins over an unknown one and says so`() {
        val top = first(rules(ViewingStyle.HOME_CINEMA), listOf(unknownRemux, trustedRemux))
        assertEquals(trustedRemux, top.stream)
        assertTrue(top.reasons.any { it.kind == ReasonKind.TRUSTED_GROUP && it.arg == "FraMeSToR|REMUX|1" })
    }

    @Test
    fun `trusted groups switched off make no difference`() {
        val off = rules(ViewingStyle.HOME_CINEMA, TrustedSettings(enabled = false))
        assertEquals(unknownRemux, first(off, listOf(unknownRemux, trustedRemux)).stream)
    }

    @Test
    fun `a web group is judged by the WEB tiers, not the remux ones`() {
        val flux = stream("Film.2016.2160p.WEB-DL.DV.HDR10.DDP5.1.Atmos.H.265-FLUX", sizeBytes = 20 * GB)
        val verdict = TrustedGroups.verdict(StreamReader.read(flux), TrustedGroups.styleLists(ViewingStyle.STREAMING_4K))
        assertEquals(TrustedList.WEB, verdict.list)
        val asRemux = TrustedGroups.verdict(StreamReader.read(trustedRemux), setOf(TrustedList.WEB))
        assertEquals(null, asRemux.list)
    }

    @Test
    fun `good small files lead in Data saver and stay neutral in Home cinema`() {
        val qxr = stream("Film.2016.1080p.BluRay.x265.10bit.AAC.5.1-Tigole", sizeBytes = 4 * GB)
        val other = stream("Film.2016.1080p.BluRay.x265.10bit.AAC.5.1-SomeGrp", sizeBytes = 4 * GB)
        assertEquals(qxr, first(rules(ViewingStyle.DATA_SAVER), listOf(other, qxr)).stream)
        val cinema = StreamChoice.rank(listOf(other, qxr), rules(ViewingStyle.HOME_CINEMA), runtimeMs = twoHours)
        assertTrue(cinema.shown.none { it.reasons.any { r -> r.kind == ReasonKind.TRUSTED_GROUP } })
    }

    @Test
    fun `known low quality groups are pushed down, hidden only when the viewer chooses so`() {
        val lq = stream("Film.2016.1080p.WEB-DL.H.264-aXXo", sizeBytes = 7 * GB)
        val plain = stream("Film.2016.1080p.WEB-DL.H.264-SomeGrp", sizeBytes = 7 * GB)
        val pushed = StreamChoice.rank(listOf(lq, plain), rules(ViewingStyle.HD_1080), runtimeMs = twoHours)
        assertEquals(plain, pushed.shown.first().stream)
        assertTrue(pushed.shown.any { it.stream == lq && it.reasons.any { r -> r.kind == ReasonKind.LOW_QUALITY_GROUP } })
        val hidden = StreamChoice.rank(listOf(lq, plain), rules(ViewingStyle.HD_1080, TrustedSettings(lowQuality = Choice.NEVER)), runtimeMs = twoHours)
        assertTrue(hidden.shown.none { it.stream == lq })
        val left = StreamChoice.rank(listOf(lq, plain), rules(ViewingStyle.HD_1080, TrustedSettings(lowQuality = Choice.DONT_MIND)), runtimeMs = twoHours)
        assertTrue(left.shown.none { it.reasons.any { r -> r.kind == ReasonKind.LOW_QUALITY_GROUP } })
    }

    @Test
    fun `the viewer's own choice for a group wins over the lists`() {
        val r = rules(ViewingStyle.HOME_CINEMA, extra = mapOf(Trait.Group("FraMeSToR") to Choice.NEVER))
        val list = StreamChoice.rank(listOf(unknownRemux, trustedRemux), r, runtimeMs = twoHours)
        assertTrue(list.shown.none { it.stream == trustedRemux })
    }

    @Test
    fun `groups Arc took off the excluded list are not counted as low quality`() {
        for (group in listOf("Tigole", "YTS", "PSA", "GalaxyRG")) {
            assertTrue(group, TrustedGroupsData.LOW_QUALITY.none { it.equals(group, ignoreCase = true) })
        }
    }

    @Test
    fun `anime titles use the anime tiers`() {
        val lists = TrustedGroups.listsInUse(ViewingStyle.RECOMMENDED, TrustedSettings(), null, anime = true)
        assertTrue(TrustedList.ANIME_BLURAY in lists && TrustedList.ANIME_WEB in lists)
        assertTrue(TrustedList.ASIAN in TrustedGroups.listsInUse(ViewingStyle.RECOMMENDED, TrustedSettings(), "ko", anime = false))
        assertTrue(TrustedGroups.listsInUse(ViewingStyle.CUSTOM, TrustedSettings(), "ko", anime = true).isEmpty())
    }
}
