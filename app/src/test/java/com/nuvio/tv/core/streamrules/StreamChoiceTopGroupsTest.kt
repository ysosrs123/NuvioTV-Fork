package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.streamrules.StreamRulesFixtures.GB
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.filmList
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.stream
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamDebridCacheState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamChoiceTopGroupsTest {
    private val twoHours = 2L * 60 * 60 * 1000
    private val episode = 24L * 60 * 1000
    private val tv = DeviceFacts(
        hdr = setOf(HdrFormat.DV_ONLY, HdrFormat.DV_HDR10, HdrFormat.HDR10, HdrFormat.HDR10_PLUS),
        passthrough = setOf(AudioFormat.TRUEHD, AudioFormat.ATMOS, AudioFormat.DTS_HD_MA, AudioFormat.DDP, AudioFormat.DTS),
        outputChannels = 8, speedMbps = 100.0, checkedAtMs = 1L
    )

    private fun rules(
        on: Boolean,
        style: ViewingStyle = ViewingStyle.RECOMMENDED,
        own: Map<Trait, Choice> = emptyMap(),
        best: BestReleases? = null,
        enabled: Boolean = true
    ) = StreamRules(
        style = style, choices = StylePresets.defaultChoices(style) + own, device = tv,
        autoPlay = AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM),
        trusted = TrustedSettings(enabled = enabled, topGroupsFirst = on), best = best
    )

    private fun pick(streams: List<Stream>, r: StreamRules, purpose: Purpose = Purpose.PLAY_BEST, anime: Boolean = false, runtime: Long = twoHours) =
        StreamChoice.pick(StreamChoice.rank(streams, r, runtimeMs = runtime, anime = anime), r, purpose)

    private fun group(p: Pick?) = p?.stream?.let { StreamReader.read(it).group }

    private val plain4k = stream("Film.2016.2160p.WEB-DL.DV.HDR10.DDP5.1.Atmos.H.265-GRP", sizeBytes = 20 * GB)
    private val tier1 = stream("Film.2016.1080p.WEB-DL.DDP5.1.H.264-FLUX", sizeBytes = 7 * GB)
    private val tier2 = stream("Film.2016.1080p.WEB-DL.DDP5.1.H.264-Flights", sizeBytes = 7 * GB)
    private val tier3 = stream("Film.2016.1080p.WEB-DL.DDP5.1.H.264-BLOOM", sizeBytes = 7 * GB)

    @Test
    fun `the highest tier present wins and says so first`() {
        val streams = listOf(plain4k, tier3, tier2, tier1)
        assertEquals("GRP", group(pick(streams, rules(on = false))))
        val on = pick(streams, rules(on = true))
        assertEquals("FLUX", group(on))
        assertEquals(Reason(ReasonKind.TOP_GROUP, "FLUX"), on?.reasons?.first())
        assertEquals("Flights", group(pick(listOf(plain4k, tier3, tier2), rules(on = true))))
        assertEquals("BLOOM", group(pick(listOf(plain4k, tier3), rules(on = true))))
    }

    @Test
    fun `tier 1 of any list competes on the usual order`() {
        val remux = stream("Film.2016.1080p.BluRay.REMUX.AVC.DTS-HD.MA.5.1-FraMeSToR", sizeBytes = 30 * GB)
        val streams = listOf(plain4k, remux, tier1)
        val r = rules(on = true)
        val list = StreamChoice.rank(streams, r, runtimeMs = twoHours)
        val expected = list.shown.first { it.stream === remux || it.stream === tier1 }
        assertEquals(3, expected.topTier)
        assertEquals(expected.stream, StreamChoice.pick(list, r, Purpose.PLAY_BEST)?.stream)
    }

    @Test
    fun `tier 1 that may buffer loses to a tier 2 that fits`() {
        val bigRemux = stream("Film.2016.2160p.BluRay.REMUX.HEVC.DV.HDR10.TrueHD.Atmos.7.1-FraMeSToR", sizeBytes = 68 * GB)
        val r = rules(on = true)
        val list = StreamChoice.rank(listOf(bigRemux, tier2, plain4k), r, runtimeMs = twoHours)
        assertEquals(Tier.MAY_BUFFER, list.shown.first { it.stream === bigRemux }.tier)
        assertEquals("Flights", group(StreamChoice.pick(list, r, Purpose.PLAY_BEST)))
    }

    @Test
    fun `a trusted copy that still has to download is passed over`() {
        val uncached = stream("Film.2016.1080p.WEB-DL.DDP5.1.H.264-FLUX", sizeBytes = 7 * GB, cache = StreamDebridCacheState.NOT_CACHED)
        assertEquals("Flights", group(pick(listOf(plain4k, uncached, tier2), rules(on = true))))
    }

    @Test
    fun `the viewer's own Prefer group comes before every list`() {
        val own = mapOf<Trait, Choice>(Trait.Group("GRP") to Choice.PREFER)
        assertEquals("GRP", group(pick(listOf(tier1, plain4k), rules(on = true, own = own))))
        val mine = stream("Film.2016.1080p.WEB-DL.DDP5.1.H.264-MINE", sizeBytes = 7 * GB)
        assertEquals("MINE", group(pick(listOf(tier1, mine), rules(on = true, own = mapOf(Trait.Group("mine") to Choice.PREFER)))))
    }

    private val bestRelease = BestRelease("bestgrp", null, 1080, SourceType.BLURAY)
    private val altRelease = BestRelease("altgrp", null, 1080, SourceType.BLURAY, alternative = true)
    private val seaDex = BestReleases(listOf(bestRelease, altRelease), emptyMap())
    private val bestEp = stream("Show.S01E01.1080p.BluRay.FLAC2.0.x265-bestgrp", sizeBytes = GB)
    private val altEp = stream("Show.S01E01.1080p.BluRay.FLAC2.0.x265-altgrp", sizeBytes = GB)
    private val fluxEp = stream("Show.S01E01.1080p.WEB-DL.DDP5.1.H.264-FLUX", sizeBytes = GB)

    @Test
    fun `SeaDex best comes before TRaSH tier 1, its alternatives after best`() {
        val r = rules(on = true, best = seaDex)
        assertEquals("bestgrp", group(pick(listOf(fluxEp, altEp, bestEp), r, anime = true, runtime = episode)))
        val alt = pick(listOf(fluxEp, altEp), r, anime = true, runtime = episode)
        assertEquals("altgrp", group(alt))
        assertEquals(Reason(ReasonKind.TOP_GROUP, "altgrp"), alt?.reasons?.first())
        val list = StreamChoice.rank(listOf(fluxEp, altEp, bestEp), r, runtimeMs = episode, anime = true)
        assertEquals(1, list.shown.first { it.stream === bestEp }.topTier)
        assertEquals(2, list.shown.first { it.stream === altEp }.topTier)
        assertEquals(3, list.shown.first { it.stream === fluxEp }.topTier)
    }

    @Test
    fun `alternatives never count as SeaDex best`() {
        assertNull(seaDex.match(altEp, StreamReader.read(altEp), tv))
        assertEquals(BestMatch.GROUP, seaDex.alternativeMatch(altEp, StreamReader.read(altEp), tv))
        assertEquals(BestMatch.GROUP, seaDex.match(bestEp, StreamReader.read(bestEp), tv))
        assertEquals(listOf(bestRelease), seaDex.withoutAlternatives()?.releases)
        assertNull(BestReleases(listOf(altRelease), emptyMap()).withoutAlternatives())
        val off = rules(on = false, best = seaDex)
        val list = StreamChoice.rank(listOf(fluxEp, altEp), off, runtimeMs = episode, anime = true)
        assertTrue(list.shown.none { r -> r.reasons.any { it.kind == ReasonKind.SEADEX_BEST } })
    }

    @Test
    fun `top groups come before source priority while on`() {
        val plex = stream("Film 1080p WEB-DL H.264 DDP5.1", addon = "Plex", server = true, sizeBytes = 7 * GB)
        val priority = SourcePriority(listOf(StreamReader.read(plex).origin, SourceKey(SourceKind.ADDON, "AIOStreams")))
        val streams = listOf(plex, tier2)
        val off = rules(on = false).copy(sourcePriority = priority)
        assertEquals("Plex", pick(streams, off, Purpose.AUTO_PLAY)?.stream?.addonName)
        val on = rules(on = true).copy(sourcePriority = priority)
        assertEquals("Flights", group(pick(streams, on, Purpose.AUTO_PLAY)))
        val list = StreamChoice.rank(streams, on, runtimeMs = twoHours)
        assertFalse(StreamChoice.canStartNow(list, on, setOf(StreamReader.read(plex).origin, SourceKey(SourceKind.ADDON, "AIOStreams"))))
    }

    @Test
    fun `off picks exactly as today for play best and auto play`() {
        val lists = listOf(filmList(), listOf(plain4k, tier3, tier2, tier1), listOf(tier1, tier2))
        for (streams in lists) {
            for (purpose in listOf(Purpose.PLAY_BEST, Purpose.AUTO_PLAY, Purpose.FALLBACK, Purpose.PREFETCH)) {
                val today = rules(on = false)
                val list = StreamChoice.rank(streams, today, runtimeMs = twoHours)
                assertTrue(list.shown.all { it.topTier == null })
                val p = StreamChoice.pick(list, today, purpose)
                assertEquals(list.shown.first().stream, p?.stream)
                assertTrue(p!!.reasons.none { it.kind == ReasonKind.TOP_GROUP })
                val trustedOff = rules(on = true, enabled = false)
                assertEquals(pick(streams, rules(on = false, enabled = false), purpose)?.stream, pick(streams, trustedOff, purpose)?.stream)
            }
        }
    }

    @Test
    fun `custom ignores the switch`() {
        val custom = StreamRules.custom(AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM), null)
        val customOn = custom.copy(trusted = TrustedSettings(topGroupsFirst = true))
        assertFalse(customOn.topGroupsFirst)
        val streams = listOf(plain4k, tier3, tier2, tier1)
        for (purpose in listOf(Purpose.PLAY_BEST, Purpose.AUTO_PLAY)) {
            val a = pick(streams, custom, purpose)
            val b = pick(streams, customOn, purpose)
            assertEquals(a?.stream, b?.stream)
            assertTrue(b!!.reasons.none { it.kind == ReasonKind.TOP_GROUP })
        }
    }

    @Test
    fun `no trusted copy leaves today's pick and no reason`() {
        val other = stream("Film.2016.1080p.WEB-DL.AAC2.0.H.264-OTHER", sizeBytes = 3 * GB)
        val streams = listOf(plain4k, other)
        val off = pick(streams, rules(on = false))
        val on = pick(streams, rules(on = true))
        assertEquals(off?.stream, on?.stream)
        assertEquals(off?.reasons, on?.reasons)
        assertTrue(on!!.reasons.none { it.kind == ReasonKind.TOP_GROUP })
    }

    @Test
    fun `the switch changes the rules version`() {
        assertNotEquals(rules(on = false).version, rules(on = true).version)
    }
}
