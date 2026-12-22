package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.streamrules.StreamRulesFixtures.GB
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

class StreamChoiceSeaDexTest {
    private val episode = 24L * 60 * 1000
    private val tv = DeviceFacts(
        hdr = setOf(HdrFormat.DV_HDR10, HdrFormat.HDR10), passthrough = setOf(AudioFormat.TRUEHD, AudioFormat.DDP),
        outputChannels = 8, speedMbps = 300.0, checkedAtMs = 1L
    )
    private val listed = "86.Eighty.Six.S01E01.REPACK.1080p.Blu-ray.Opus2.0.x265-unlisted.mkv"
    private val release = BestRelease("unlisted", "f5b708c6cdad4c378309f4f81c7044a90c7c5b60", 1080, SourceType.BLURAY)
    private val best = BestReleases(listOf(release), mapOf(BestReleases.fileKey(listed)!! to release))

    private fun rules(
        style: ViewingStyle = ViewingStyle.RECOMMENDED, own: Map<Trait, Choice> = emptyMap(), device: DeviceFacts = tv,
        trusted: TrustedSettings = TrustedSettings(), aggregators: Map<String, AggregatorMode> = emptyMap(), best: BestReleases? = this.best
    ) = StreamRules(style = style, choices = StylePresets.defaultChoices(style) + own, device = device, trusted = trusted,
        aggregators = aggregators, autoPlay = AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM), best = best)

    private fun rank(streams: List<Stream>, rules: StreamRules) = StreamChoice.rank(streams, rules, runtimeMs = episode, anime = true)
    private fun RankedStream.seaDex() = reasons.firstOrNull { it.kind == ReasonKind.SEADEX_BEST }?.arg

    private val web = stream("86.Eighty.Six.S01E01.2160p.WEB-DL.AAC2.0.H.264-Upscaler", sizeBytes = GB)
    private val exact = stream("86 S01E01 1080p", filename = listed, sizeBytes = 2 * GB)

    @Test
    fun `the listed release leads and says why first`() {
        assertEquals(web, rank(listOf(web, exact), rules(best = null)).shown.first().stream)
        val top = rank(listOf(web, exact), rules()).shown.first()
        assertEquals(exact, top.stream)
        assertEquals(Reason(ReasonKind.SEADEX_BEST, "RELEASE"), top.reasons.first())
    }

    @Test
    fun `an info hash names the release whatever the stream is called`() {
        val byHash = stream("Cached torrent", infoHash = "F5B708C6CDAD4C378309F4F81C7044A90C7C5B60")
        assertEquals(BestMatch.RELEASE, best.match(byHash, StreamReader.read(byHash), tv))
    }

    @Test
    fun `the group counts only for the same kind of release`() {
        fun match(name: String) = stream(name).let { best.match(it, StreamReader.read(it), tv) }
        assertEquals(BestMatch.GROUP, match("86.Eighty.Six.S01E02.1080p.BluRay.x265-unlisted"))
        assertNull(match("86.Eighty.Six.S01E02.720p.BluRay.x265-unlisted"))
        assertNull(match("86.Eighty.Six.S01E02.1080p.WEB-DL.x265-unlisted"))
        assertNull(match("86.Eighty.Six.S01E02.1080p.BluRay.x265-other"))
    }

    @Test
    fun `the viewer's Never and hidden groups win`() {
        val never = rank(listOf(web, exact), rules(own = mapOf(Trait.Codec(VideoCodec.HEVC) to Choice.NEVER)))
        assertTrue(never.hidden.any { it.stream == exact && it.tier == Tier.HIDDEN_BY_STYLE })
        val group = rank(listOf(web, exact), rules(own = mapOf(Trait.Group("unlisted") to Choice.DONT_MIND)))
        assertNull(group.shown.first { it.stream == exact }.seaDex())
    }

    @Test
    fun `what the viewer prefers stays ahead, and the listed release stays visible`() {
        val preferred = stream("86.Eighty.Six.S01E01.1080p.WEB-DL.AAC2.0.H.264-Mine", sizeBytes = GB)
        val ranked = rank(listOf(exact, preferred), rules(own = mapOf(Trait.Group("Mine") to Choice.PREFER)))
        assertEquals(preferred, ranked.shown.first().stream)
        assertEquals("RELEASE", ranked.shown.first { it.stream == exact }.seaDex())
    }

    @Test
    fun `a format this TV can't play stays hidden and a slow one isn't raised`() {
        val fails = rank(listOf(web, exact), rules(device = tv.copy(codecs = mapOf(VideoCodec.HEVC to CodecVerdict.FAILS))))
        assertEquals(Tier.HIDDEN_FOR_TV, fails.hidden.first { it.stream == exact }.tier)
        val slow = rank(listOf(web, exact), rules(device = tv.copy(codecs = mapOf(VideoCodec.HEVC to CodecVerdict.SLOW))))
        assertEquals(web, slow.shown.first().stream)
    }

    @Test
    fun `a release still to download doesn't pass one that is ready`() {
        val waiting = exact.copy(debridCacheStatus = exact.debridCacheStatus!!.copy(state = StreamDebridCacheState.NOT_CACHED))
        assertEquals(web, rank(listOf(web, waiting), rules()).shown.first().stream)
        val webWaiting = web.copy(debridCacheStatus = web.debridCacheStatus!!.copy(state = StreamDebridCacheState.NOT_CACHED))
        assertEquals(waiting, rank(listOf(webWaiting, waiting), rules()).shown.first().stream)
    }

    @Test
    fun `a listed release stays in view when doubtful ones are hidden`() {
        val good = (1..10).map { stream("86.Eighty.Six.S01E01.1080p.WEB-DL.AAC2.0.H.264-Grp$it", sizeBytes = (900L + 60 * it) * 1_000_000L) }
        val small = exact.copy(behaviorHints = exact.behaviorHints!!.copy(videoSize = 60_000_000L))
        assertTrue(rank(good + small, rules(best = null)).hidden.any { it.stream == small })
        assertTrue(rank(good + small, rules()).shown.any { it.stream == small })
    }

    @Test
    fun `Custom and add-ons that decide for themselves are untouched`() {
        val custom = rules().copy(style = ViewingStyle.CUSTOM)
        assertEquals(rank(listOf(web, exact), custom.copy(best = null)).streams, rank(listOf(web, exact), custom).streams)
        assertTrue(rank(listOf(web, exact), custom).shown.all { it.seaDex() == null })
        val decides = rules(aggregators = mapOf("AIOStreams" to AggregatorMode.ADDON_DECIDES))
        val ranked = rank(listOf(web, exact), decides)
        assertEquals(listOf(web, exact), ranked.streams)
        assertTrue(ranked.shown.all { it.seaDex() == null })
    }

    @Test
    fun `an answer changes the rules version, no answer doesn't`() {
        assertNotEquals(rules(best = null).version, rules().version)
        assertEquals(rules().version, rules(best = BestReleases(listOf(release), mapOf(BestReleases.fileKey(listed)!! to release))).version)
        assertFalse(rules(trusted = TrustedSettings(switchedOff = TrustedLine.ANIME.lists)).usesSeaDex)
        assertFalse(rules(trusted = TrustedSettings(enabled = false)).usesSeaDex)
        assertFalse(rules(style = ViewingStyle.CUSTOM).usesSeaDex)
        assertTrue(rules().usesSeaDex)
    }

    @Test
    fun `a Dolby Vision only release counts only on a TV that shows it`() {
        val dv = release.copy(needs = setOf(HdrFormat.DV_ONLY, HdrFormat.DV_HDR10))
        val list = BestReleases(listOf(dv), mapOf(BestReleases.fileKey(listed)!! to dv))
        assertEquals(BestMatch.RELEASE, list.match(exact, StreamReader.read(exact), tv))
        assertNull(list.match(exact, StreamReader.read(exact), tv.copy(hdr = setOf(HdrFormat.HDR10))))
    }
}
