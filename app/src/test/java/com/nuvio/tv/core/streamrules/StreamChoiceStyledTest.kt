package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.streamrules.StreamRulesFixtures.GB
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.filmList
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.stream
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.domain.model.StreamDebridCacheState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamChoiceStyledTest {
    private val twoHours = 2L * 60 * 60 * 1000
    private val dvTv = DeviceFacts(
        hdr = setOf(HdrFormat.DV_ONLY, HdrFormat.DV_HDR10, HdrFormat.HDR10, HdrFormat.HDR10_PLUS),
        passthrough = setOf(AudioFormat.TRUEHD, AudioFormat.ATMOS, AudioFormat.DTS_HD_MA, AudioFormat.DDP, AudioFormat.DTS),
        outputChannels = 8, speedMbps = 100.0, checkedAtMs = 1L
    )
    private val hdr10Tv = dvTv.copy(hdr = setOf(HdrFormat.HDR10))
    private val auto = AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM)

    private fun rules(style: ViewingStyle, device: DeviceFacts = dvTv, extra: Map<Trait, Choice> = emptyMap(), sound: SoundSystem = SoundSystem.AUTOMATIC) =
        StreamRules(style = style, sound = sound, choices = StylePresets.defaultChoices(style) + extra, autoPlay = auto, device = device)

    private fun rank(r: StreamRules, streams: List<com.nuvio.tv.domain.model.Stream> = filmList()) = StreamChoice.rank(streams, r, runtimeMs = twoHours)

    @Test
    fun `recommended plays 4K Dolby Vision web at 100 Mbps and puts the big remux under may buffer`() {
        val list = rank(rules(ViewingStyle.RECOMMENDED))
        val best = list.shown.first()
        assertEquals(Tier.BEST, best.tier)
        assertTrue(best.stream.name!!.contains("2160p.WEB-DL.DV.HDR10"))
        assertEquals(Tier.MAY_BUFFER, list.shown.first { it.traits.source == SourceType.REMUX && it.traits.resolution == 2160 }.tier)
        assertTrue(list.hidden.any { it.traits.source == SourceType.CAM && it.tier == Tier.HIDDEN_BY_STYLE })
    }

    @Test
    fun `home cinema puts the 4K remux first, also with TV speakers`() {
        assertEquals(SourceType.REMUX, rank(rules(ViewingStyle.HOME_CINEMA)).shown.first().traits.source)
        val speakers = rank(rules(ViewingStyle.HOME_CINEMA, sound = SoundSystem.TV_SPEAKERS), listOf(
            stream("Film.2160p.BluRay.REMUX.HEVC.DV.HDR10.TrueHD.Atmos.7.1.AC3.5.1-FraMeSToR", sizeBytes = 68 * GB),
            stream("Film.2160p.WEB-DL.DV.HDR10.DDP5.1.Atmos.H.265-FLUX", sizeBytes = 21 * GB)
        ))
        val top = speakers.shown.first()
        assertEquals(SourceType.REMUX, top.traits.source)
        assertTrue(top.reasons.any { it.kind == ReasonKind.CORE_TRACK })
    }

    @Test
    fun `a TV without Dolby Vision hides Dolby Vision only files and plays the rest as HDR10`() {
        val list = rank(rules(ViewingStyle.RECOMMENDED, device = hdr10Tv))
        assertTrue(list.hidden.any { it.tier == Tier.HIDDEN_FOR_TV && it.traits.hdr == setOf(HdrFormat.DV_ONLY) })
        val top = list.shown.first()
        assertTrue(top.reasons.any { it.kind == ReasonKind.PLAYS_AS_HDR10 })
    }

    @Test
    fun `a codec the Format check failed is hidden for this TV under every style`() {
        val noAv1 = dvTv.copy(codecs = mapOf(VideoCodec.AV1 to CodecVerdict.FAILS))
        for (style in ViewingStyle.entries.filter { it != ViewingStyle.CUSTOM }) {
            val list = rank(rules(style, device = noAv1))
            assertTrue(style.name, list.shown.none { it.traits.videoCodec == VideoCodec.AV1 })
            assertTrue(style.name, list.hidden.any { it.traits.videoCodec == VideoCodec.AV1 && it.tier == Tier.HIDDEN_FOR_TV })
        }
    }

    @Test
    fun `never remux and never VC-1 hide them, must have keeps only matches, and the list is never empty`() {
        val list = rank(rules(ViewingStyle.RECOMMENDED, extra = mapOf(Trait.Source(SourceType.REMUX) to Choice.NEVER)))
        assertTrue(list.shown.none { it.traits.source == SourceType.REMUX })
        val vc1 = rank(rules(ViewingStyle.RECOMMENDED, extra = mapOf(Trait.Codec(VideoCodec.VC1) to Choice.NEVER)), listOf(
            stream("Film.1080p.BluRay.REMUX.VC-1.DTS-HD.MA.5.1-GRP"), stream("Film.1080p.BluRay.x264.DTS-GRP")
        ))
        assertEquals(1, vc1.shown.size)
        val must = rank(rules(ViewingStyle.RECOMMENDED, extra = mapOf(Trait.Hdr(HdrFormat.HDR10_PLUS) to Choice.MUST)))
        assertTrue(must.nothingMatched)
        assertTrue(must.shown.isNotEmpty())
    }

    @Test
    fun `an audio never keeps a stream that has another allowed track`() {
        val streams = listOf(
            stream("Film.1080p.BluRay.REMUX.AVC.DTS-HD.MA.5.1.AC3.5.1-GRP"),
            stream("Film.1080p.BluRay.REMUX.AVC.DTS-HD.MA.5.1-OTHER")
        )
        val list = rank(rules(ViewingStyle.RECOMMENDED, extra = mapOf(Trait.Audio(AudioFormat.DTS_HD_MA) to Choice.NEVER)), streams)
        assertEquals(1, list.shown.size)
        assertTrue(list.shown.first().stream.name!!.contains("AC3"))
    }

    @Test
    fun `source priority plays the first source with a good match even if a lower one is better`() {
        val plex = stream("Film 1080p WEB-DL H.264 DDP5.1", addon = "Plex", server = true, sizeBytes = 7 * GB)
        val streams = filmList() + plex
        val priority = SourcePriority(listOf(StreamReader.read(plex).origin, SourceKey(SourceKind.ADDON, "AIOStreams")))
        val r = rules(ViewingStyle.HD_1080).copy(sourcePriority = priority)
        val list = rank(r, streams)
        val pick = StreamChoice.pick(list, r, Purpose.AUTO_PLAY)
        assertEquals("Plex", pick?.stream?.addonName)
        val noPriority = StreamChoice.pick(rank(rules(ViewingStyle.HD_1080), streams), rules(ViewingStyle.HD_1080), Purpose.AUTO_PLAY)
        assertEquals("AIOStreams", noPriority?.stream?.addonName)
    }

    @Test
    fun `source priority waits only for the sources above the best ready stream`() {
        val plex = stream("Film 1080p WEB-DL H.264", addon = "Plex", server = true, sizeBytes = 7 * GB)
        val plexKey = StreamReader.read(plex).origin
        val priority = SourcePriority(listOf(plexKey, SourceKey(SourceKind.ADDON, "AIOStreams")))
        val r = rules(ViewingStyle.HD_1080).copy(sourcePriority = priority)
        val list = rank(r, listOf(plex))
        assertTrue(StreamChoice.canStartNow(list, r, setOf(plexKey)))
        assertFalse(StreamChoice.canStartNow(list, r.copy(sourcePriority = priority.copy(order = priority.order.reversed())), setOf(plexKey)))
    }

    @Test
    fun `manual auto play still picks nothing, but Play best does`() {
        val r = rules(ViewingStyle.RECOMMENDED).copy(autoPlay = AutoPlayRules(mode = StreamAutoPlayMode.MANUAL))
        val list = rank(r)
        assertNull(StreamChoice.pick(list, r, Purpose.AUTO_PLAY))
        assertEquals(list.shown.first().stream, StreamChoice.pick(list, r, Purpose.PLAY_BEST)?.stream)
    }

    @Test
    fun `a small episode in a cached season pack does not sit under may buffer`() {
        val episode = stream("Show.S01-S05.2160p.HEVC.DD5.1\nShow - S02E11.mp4\n💾 1.48 GB", cache = StreamDebridCacheState.CACHED)
        val cached = episode.copy(debridCacheStatus = episode.debridCacheStatus!!.copy(cachedSize = 108_662_672_589L))
        val item = StreamChoice.rank(listOf(cached), rules(ViewingStyle.RECOMMENDED), runtimeMs = 57L * 60 * 1000).shown.single()
        assertEquals(Tier.BEST, item.tier)
        assertTrue(item.traits.bitrateMbps!! < 5.0)
    }

    @Test
    fun `an add-on that decides keeps its own order`() {
        val streams = filmList()
        val r = rules(ViewingStyle.HOME_CINEMA).copy(aggregators = mapOf("AIOStreams" to AggregatorMode.ADDON_DECIDES))
        val list = rank(r, streams)
        val incoming = streams.filter { s -> list.shown.any { it.stream === s } }
        assertEquals(incoming, list.streams)
    }

    @Test
    fun `an add-on that decides still loses what the viewer set to Never, but not what the style hides`() {
        val av1 = stream("Film.1080p.WEB-DL.AV1.Opus.5.1-GRP", addon = "AIOStreams", sizeBytes = 3 * GB)
        val av1ThreeD = stream("Film.1080p.3D.BluRay.AV1-GRP", addon = "AIOStreams", sizeBytes = 5 * GB)
        val threeD = stream("Film.1080p.3D.BluRay.x264-GRP", addon = "AIOStreams", sizeBytes = 8 * GB)
        val hevc = stream("Film.1080p.WEB-DL.HEVC.DDP5.1-GRP", addon = "AIOStreams", sizeBytes = 4 * GB)
        val r = rules(ViewingStyle.RECOMMENDED, extra = mapOf(Trait.Codec(VideoCodec.AV1) to Choice.NEVER))
            .copy(aggregators = mapOf("AIOStreams" to AggregatorMode.ADDON_DECIDES))
        val list = rank(r, listOf(av1, av1ThreeD, threeD, hevc))
        assertEquals(listOf(threeD, hevc), list.streams)
        assertEquals(setOf(av1, av1ThreeD), list.hidden.map { it.stream }.toSet())
        assertTrue(list.hidden.all { it.tier == Tier.HIDDEN_BY_STYLE && it.reasons.first().kind == ReasonKind.NEVER_CHOICE })
        assertEquals(threeD, StreamChoice.pick(list, r, Purpose.AUTO_PLAY)?.stream)
    }

    @Test
    fun `low quality groups set to Never are hidden for an add-on that decides`() {
        val low = stream("Film.1080p.WEB-DL.x264-RARBG", addon = "AIOStreams", sizeBytes = 2 * GB)
        val fine = stream("Film.1080p.WEB-DL.HEVC.DDP5.1-GRP", addon = "AIOStreams", sizeBytes = 4 * GB)
        val r = rules(ViewingStyle.RECOMMENDED).copy(aggregators = mapOf("AIOStreams" to AggregatorMode.ADDON_DECIDES))
        assertEquals(listOf(low, fine), rank(r, listOf(low, fine)).streams)
        assertEquals(listOf(fine), rank(r.copy(trusted = TrustedSettings(lowQuality = Choice.NEVER)), listOf(low, fine)).streams)
    }

    @Test
    fun `the same release from two services shows once and plays the ready copy`() {
        val ready = stream("Film.2160p.WEB-DL.DV.HDR10.DDP5.1.H.265-FLUX", addon = "Comet", sizeBytes = 21 * GB)
        val notReady = stream("Film.2160p.WEB-DL.DV.HDR10.DDP5.1.H.265-FLUX", addon = "AIOStreams", sizeBytes = 21 * GB, cache = StreamDebridCacheState.NOT_CACHED)
        val list = rank(rules(ViewingStyle.STREAMING_4K), listOf(notReady, ready))
        assertEquals(1, list.shown.size)
        assertEquals("Comet", list.shown.first().stream.addonName)
        assertEquals(listOf(notReady), list.shown.first().alsoOn)
    }

    @Test
    fun `binge group still wins under a style`() {
        val streams = listOf(
            stream("Show.S01E02.2160p.WEB-DL.DV.HDR10.H.265-GRP", bingeGroup = "a"),
            stream("Show.S01E02.1080p.WEB-DL.H.264-GRP", bingeGroup = "b")
        )
        val r = rules(ViewingStyle.RECOMMENDED)
        val pick = StreamChoice.pick(rank(r, streams), r, Purpose.NEXT_EPISODE, PickContext(bingeGroup = "b"))
        assertEquals("b", pick?.stream?.behaviorHints?.bingeGroup)
    }

    @Test
    fun `the rules version changes when a choice changes`() {
        val a = rules(ViewingStyle.RECOMMENDED)
        assertFalse(a.version == a.copy(choices = a.choices + (Trait.Source(SourceType.REMUX) to Choice.NEVER)).version)
        assertEquals(a.version, rules(ViewingStyle.RECOMMENDED).version)
    }

    @Test
    fun `unknown groups, expert patterns and the original language can be chosen like any other line`() {
        val streams = listOf(
            stream("Film.2016.1080p.WEB-DL.H.264", sizeBytes = 7 * GB),
            stream("Film.2016.1080p.WEB-DL.H.264-FLUX", sizeBytes = 7 * GB),
            stream("Film.2016.1080p.WEB-DL.ITA.H.264-GRP", sizeBytes = 7 * GB)
        )
        val unknown = rank(rules(ViewingStyle.HD_1080, extra = mapOf(Trait.UnknownGroup to Choice.NEVER)), streams)
        assertTrue(unknown.shown.none { it.traits.group == null })
        val pattern = rank(rules(ViewingStyle.HD_1080, extra = mapOf(Trait.Pattern("\\bflux\\b") to Choice.NEVER)), streams)
        assertTrue(pattern.shown.none { it.stream.name!!.endsWith("FLUX") })
        val broken = rank(rules(ViewingStyle.HD_1080, extra = mapOf(Trait.Pattern("([unclosed") to Choice.NEVER)), streams)
        assertEquals(3, broken.shown.size)
        val original = StreamChoice.rank(streams, rules(ViewingStyle.HD_1080, extra = mapOf(Trait.OriginalLanguage to Choice.MUST)), runtimeMs = twoHours, originalLanguage = "it")
        assertEquals(1, original.shown.size)
        val noLanguageKnown = rank(rules(ViewingStyle.HD_1080, extra = mapOf(Trait.OriginalLanguage to Choice.MUST)), streams)
        assertEquals(3, noLanguageKnown.shown.size)
    }

    @Test
    fun `with the speed switch off the big remux takes its place by quality and keeps the warning`() {
        val slowLine = rules(ViewingStyle.HOME_CINEMA, device = dvTv.copy(speedMbps = 60.0))
        assertEquals(Tier.MAY_BUFFER, rank(slowLine).shown.first { it.traits.source == SourceType.REMUX && it.traits.resolution == 2160 }.tier)
        val off = slowLine.copy(stayWithinSpeed = false)
        val list = rank(off)
        val top = list.shown.first()
        assertEquals(SourceType.REMUX, top.traits.source)
        assertEquals(2160, top.traits.resolution)
        assertEquals(Tier.BEST, top.tier)
        assertTrue(top.reasons.any { it.kind == ReasonKind.MAY_BUFFER })
        assertFalse(top.reasons.any { it.kind == ReasonKind.FITS_SPEED })
        assertTrue(list.shown.none { it.tier == Tier.MAY_BUFFER })
        assertEquals(top.stream, StreamChoice.pick(list, off, Purpose.PLAY_BEST)!!.stream)
        assertTrue(slowLine.version != off.version)
    }

    @Test
    fun `only a stream that fits says it fits the speed`() {
        val shown = rank(rules(ViewingStyle.RECOMMENDED)).shown
        val slow = shown.filter { it.tier == Tier.MAY_BUFFER }
        assertTrue(slow.isNotEmpty())
        assertTrue(slow.none { item -> item.reasons.any { it.kind == ReasonKind.FITS_SPEED } })
        assertTrue(shown.first().reasons.any { it.kind == ReasonKind.FITS_SPEED })
    }

    private val losslessAtmos = stream("Film.2160p.BluRay.REMUX.HEVC.DV.TrueHD.Atmos.7.1-GRP", sizeBytes = 60 * GB)
    private val plusAtmos = stream("Film.2160p.BluRay.REMUX.HEVC.DV.DDP.Atmos.5.1-GRP", sizeBytes = 60 * GB)

    private fun soundbar(passthrough: Set<AudioFormat>) =
        rules(ViewingStyle.HOME_CINEMA, device = dvTv.copy(passthrough = passthrough), sound = SoundSystem.SOUNDBAR)

    @Test
    fun `a soundbar that takes TrueHD gets the lossless Atmos track first and is told so`() {
        val list = rank(soundbar(setOf(AudioFormat.TRUEHD, AudioFormat.ATMOS, AudioFormat.DDP)), listOf(plusAtmos, losslessAtmos))
        assertEquals(losslessAtmos, list.shown.first().stream)
        assertTrue(list.shown.first().reasons.any { it.kind == ReasonKind.ATMOS })
        val dtsHd = stream("Film.2160p.BluRay.REMUX.HEVC.DV.DTS-HD.MA.5.1-GRP", sizeBytes = 60 * GB)
        val takesDts = rank(soundbar(setOf(AudioFormat.DTS_HD_MA, AudioFormat.DDP)), listOf(dtsHd))
        assertTrue(takesDts.shown.first().reasons.any { it.kind == ReasonKind.LOSSLESS })
    }

    @Test
    fun `a soundbar that only takes Dolby Digital Plus gets the Dolby Digital Plus Atmos track first`() {
        val list = rank(soundbar(setOf(AudioFormat.DDP, AudioFormat.ATMOS)), listOf(losslessAtmos, plusAtmos))
        assertEquals(plusAtmos, list.shown.first().stream)
        assertTrue(list.shown.none { item -> item.reasons.any { it.kind == ReasonKind.LOSSLESS } })

    }

    @Test
    fun `a TrueHD Atmos copy with a Dolby Digital core does not promise Atmos to a soundbar that only takes Dolby Digital Plus`() {
        val ubi = stream("Film.2160p.BDRip.HEVC.DV.TrueHD.7.1.Atmos.DD.5.1-UBi", sizeBytes = 17 * GB)
        val bar = soundbar(setOf(AudioFormat.DDP, AudioFormat.ATMOS))
        val item = rank(bar, listOf(ubi)).shown.single()
        assertTrue(item.reasons.none { it.kind == ReasonKind.ATMOS })
        assertTrue(item.reasons.none { it.kind == ReasonKind.LOSSLESS })
        val takesTrueHd = rank(soundbar(setOf(AudioFormat.TRUEHD, AudioFormat.DDP, AudioFormat.ATMOS)), listOf(ubi)).shown.single()
        assertTrue(takesTrueHd.reasons.any { it.kind == ReasonKind.ATMOS })
        val plus = rank(bar, listOf(plusAtmos)).shown.single()
        assertTrue(plus.reasons.any { it.kind == ReasonKind.ATMOS })
    }

    @Test
    fun `DTS-HD MA counts only when the soundbar takes DTS-HD MA`() {
        val dtsHd = losslessAtmos.copy(name = "Film.2160p.BluRay.REMUX.HEVC.DV.DTS-HD.MA.5.1-GRP")
        val traits = StreamReader.read(dtsHd)
        assertTrue(StreamChoice.soundbarTakesLossless(traits, dvTv.copy(passthrough = setOf(AudioFormat.DTS_HD_MA))))
        assertFalse(StreamChoice.soundbarTakesLossless(traits, dvTv.copy(passthrough = setOf(AudioFormat.TRUEHD))))
        assertFalse(StreamChoice.soundbarTakesLossless(traits, dvTv.copy(passthrough = setOf(AudioFormat.DTS_HD_MA), checkedAtMs = null)))
    }

    @Test
    fun `Play best taken from a source further up says where it comes from`() {
        val remux = stream("Film.2160p.BluRay.REMUX.HEVC.DV.TrueHD.Atmos.7.1-FraMeSToR", sizeBytes = 60 * GB)
        val own = stream("Film 2160p HEVC DV TrueHD 7.1", sizeBytes = 50 * GB, server = true)
        val first = SourcePriority(listOf(SourceKey(SourceKind.MEDIA_SERVER, "any")), byKind = true)
        val r = rules(ViewingStyle.HOME_CINEMA).copy(sourcePriority = first)
        val list = rank(r, listOf(remux, own))
        assertEquals(remux, list.shown.first().stream)
        val pick = StreamChoice.pick(list, r, Purpose.PLAY_BEST)!!
        assertEquals(own, pick.stream)
        assertEquals(ReasonKind.SOURCE_PRIORITY, pick.reasons.first().kind)
        val plain = StreamChoice.pick(rank(rules(ViewingStyle.HOME_CINEMA), listOf(remux, own)), rules(ViewingStyle.HOME_CINEMA), Purpose.PLAY_BEST)!!
        assertTrue(plain.reasons.none { it.kind == ReasonKind.SOURCE_PRIORITY })
    }

    @Test
    fun `best quality auto play takes the style's own top stream`() {
        val bestQuality = AutoPlayRules(mode = StreamAutoPlayMode.QUALITY_RANK)
        listOf(ViewingStyle.RECOMMENDED, ViewingStyle.HOME_CINEMA, ViewingStyle.HD_1080, ViewingStyle.DATA_SAVER).forEach { style ->
            val r = rules(style).copy(autoPlay = bestQuality)
            val list = rank(r)
            assertEquals(style.name, list.shown.first().stream, StreamChoice.pick(list, r, Purpose.AUTO_PLAY)!!.stream)
            assertEquals(style.name, list.shown.first().stream, StreamChoice.pick(list, r, Purpose.NEXT_EPISODE)!!.stream)
        }
    }

    @Test
    fun `the same release from another source takes over from a busy host`() {
        val r = rules(ViewingStyle.STREAMING_4K)
        val name = "Film.2160p.WEB-DL.DV.HDR10.DDP5.1.H.265-FLUX"
        val row = stream(name, addon = "Comet", sizeBytes = 21 * GB)
        val copy = stream(name, addon = "AIOStreams", sizeBytes = 21 * GB)
        val notReady = stream(name, addon = "Torrentio", sizeBytes = 21 * GB, cache = StreamDebridCacheState.NOT_CACHED)
        val lesser = stream("Film.1080p.WEB-DL.DDP5.1.H.264-FLUX", addon = "Comet", sizeBytes = 7 * GB)
        val list = rank(r, listOf(row, notReady, copy, lesser))
        assertEquals(2, list.shown.size)
        val pick = StreamChoice.pick(list, r, Purpose.AUTO_PLAY, PickContext(busy = setOf(row)))!!
        assertEquals(copy, pick.stream)
        assertEquals(StreamChoice.pick(list, r, Purpose.AUTO_PLAY)!!.reasons, pick.reasons)
        assertEquals(lesser, StreamChoice.pick(list, r, Purpose.AUTO_PLAY, PickContext(busy = setOf(row, copy)))!!.stream)
    }

    @Test
    fun `a busy row that may be ready does not move to a copy that needs a download`() {
        val r = rules(ViewingStyle.STREAMING_4K)
        val name = "Film.2160p.WEB-DL.DV.HDR10.DDP5.1.H.265-FLUX"
        val unsure = stream(name, addon = "Comet", sizeBytes = 21 * GB, cache = null, url = null).copy(nzbUrl = "https://indexer.example/a.nzb")
        val traits = StreamReader.read(unsure)
        assertEquals(Readiness.UNKNOWN, traits.readiness)
        val torrent = stream(name, addon = "Torrentio", sizeBytes = 21 * GB, cache = null, url = null, infoHash = "abcdef0123456789abcdef0123456789abcdef01")
        val next = stream("Film.2160p.WEB-DL.HDR10.DDP5.1.H.265-NTb", addon = "Comet", sizeBytes = 18 * GB)
        val row = RankedStream(unsure, traits, Tier.BEST, emptyList(), alsoOn = listOf(torrent))
        val list = RankedList(1L, listOf(row, RankedStream(next, StreamReader.read(next), Tier.GOOD, emptyList())), emptyList(), false, listOf(unsure, torrent, next))
        assertEquals(unsure, StreamChoice.pick(list, r, Purpose.PLAY_BEST)!!.stream)
        val picked = StreamChoice.pick(list, r, Purpose.PLAY_BEST, PickContext(busy = setOf(unsure)))!!.stream
        assertEquals(next, picked)
    }

    @Test
    fun `source priority does not start early for a source on a busy host`() {
        val first = stream("Film 1080p WEB-DL H.264 DDP5.1", addon = "Comet", sizeBytes = 7 * GB)
        val key = StreamReader.read(first).origin
        val r = rules(ViewingStyle.HD_1080).copy(sourcePriority = SourcePriority(listOf(key, SourceKey(SourceKind.ADDON, "AIOStreams"))))
        val list = rank(r, listOf(first))
        assertTrue(StreamChoice.canStartNow(list, r, setOf(key)))
        assertFalse(StreamChoice.canStartNow(list, r, setOf(key), busy = setOf(first)))
    }

    @Test
    fun `a busy host gives way to the next best, but not to one that may buffer`() {
        for (purpose in listOf(Purpose.AUTO_PLAY, Purpose.PLAY_BEST, Purpose.NEXT_EPISODE, Purpose.FALLBACK)) {
            val r = rules(ViewingStyle.RECOMMENDED)
            val list = rank(r)
            val first = StreamChoice.pick(list, r, purpose)!!.stream
            val next = StreamChoice.pick(list, r, purpose, PickContext(busy = setOf(first)))!!.stream
            assertFalse(next === first)
            val smooth = list.shown.filter { it.tier != Tier.MAY_BUFFER }.map { it.stream }.toSet()
            assertTrue(next in smooth)
            assertEquals(first, StreamChoice.pick(list, r, purpose, PickContext(busy = smooth))!!.stream)
            assertEquals(first, StreamChoice.pick(list, r, purpose, PickContext(busy = list.streams.toSet()))!!.stream)
        }
    }

    @Test
    fun `best quality auto play agrees with the list when labels and size disagree`() {
        val large = stream("Film.2160p.WEB-DL.HDR10.H.265-GRP", sizeBytes = 13 * GB)
        val small = stream("Film.2160p.WEB-DL.DV.HDR10.TrueHD.Atmos.7.1.H.265-GRP", sizeBytes = 3 * GB)
        val r = rules(ViewingStyle.HOME_CINEMA).copy(autoPlay = AutoPlayRules(mode = StreamAutoPlayMode.QUALITY_RANK))
        val list = rank(r, listOf(small, large))
        assertEquals(list.shown.first().stream, StreamChoice.pick(list, r, Purpose.AUTO_PLAY)!!.stream)
    }

    private val unnamed = "HEVC HDR10 DTS-HD MA 5.1"
    private val remux1080 = stream("Film.2012.1080p.BluRay.REMUX.AVC.DTS-HD.MA.5.1-FraMeSToR", sizeBytes = 28 * GB)

    private fun score(name: String, gb: Double, style: ViewingStyle = ViewingStyle.HOME_CINEMA, device: DeviceFacts = dvTv): Double =
        rank(rules(style, device), listOf(stream(name, sizeBytes = (gb * GB).toLong()))).shown.single().score

    @Test
    fun `home cinema counts a big lossless file of unknown kind like a Blu-ray release`() {
        val server = stream("Silo 2160p English $unnamed", addon = "Silo", sizeBytes = 22 * GB, server = true)
        fun first(device: DeviceFacts) = StreamChoice.rank(listOf(remux1080, server), rules(ViewingStyle.HOME_CINEMA, device), runtimeMs = twoHours, originalLanguage = "en").shown.first().stream
        assertEquals(server, first(dvTv))
        assertEquals("speed not measured", remux1080, first(dvTv.copy(speedMbps = null)))
        assertEquals(14.0, score("2160p $unnamed", 22.0) - score("2160p $unnamed", 12.0), 0.01)
        assertEquals("1080p", 14.0, score("1080p $unnamed", 14.0) - score("1080p $unnamed", 8.0), 0.01)
    }

    @Test
    fun `an unknown kind stays unknown without a measured speed, over it, without lossless sound and in the other styles`() {
        val small = score("2160p $unnamed", 12.0)
        assertEquals("speed not measured", small, score("2160p $unnamed", 22.0, device = dvTv.copy(speedMbps = null)), 0.01)
        assertEquals("over the speed", small, score("2160p $unnamed", 90.0), 0.01)
        assertEquals("streaming sound", score("2160p HEVC HDR10 DDP5.1", 12.0), score("2160p HEVC HDR10 DDP5.1", 22.0), 0.01)
        val named = "Film.2160p.WEB-DL.HDR10.HEVC.DTS-HD.MA.5.1-GRP"
        assertEquals("says it is a web release", score(named, 12.0), score(named, 22.0), 0.01)
        for (style in ViewingStyle.entries - setOf(ViewingStyle.HOME_CINEMA, ViewingStyle.CUSTOM, ViewingStyle.DATA_SAVER, ViewingStyle.QUICK_START, ViewingStyle.HD_1080))
            assertEquals(style.name, score("2160p $unnamed", 12.0, style), score("2160p $unnamed", 22.0, style), 0.01)
    }

    @Test
    fun `a doubtful remux doesn't gain by leaving its kind out`() {
        val sound = "2160p HEVC HDR10 DDP5.1"
        val named = score("Film.2160p.REMUX.HDR10.HEVC.DDP5.1-GRP", 23.4)
        assertEquals("the penalty", 10.0, score("Film.2160p.REMUX.HDR10.HEVC.DDP5.1-GRP", 40.0) - named, 0.01)
        assertEquals("no disc points", score(sound, 12.0), score(sound, 23.4), 0.01)
        assertTrue("$named", score(sound, 23.4) < named)
        assertFalse(StreamReader.read(stream(sound, sizeBytes = 23 * GB), twoHours).let { it.source != SourceType.UNKNOWN })
    }
}
