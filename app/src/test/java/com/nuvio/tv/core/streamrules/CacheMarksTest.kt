package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.player.StreamQualityRank
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.GB
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.stream
import com.nuvio.tv.data.local.StreamAutoPlayMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CacheMarksTest {
    private val resolve = "https://aio.test/api/v1/debrid/playback/abc/0/film.mkv"
    private val file = "https://films.test/film.mkv"
    private val twoHours = 2L * 60 * 60 * 1000

    private fun link(name: String, details: String? = null, addon: String = "AIOStreams", url: String = resolve) =
        stream(name, addon = addon, cache = null, url = url).copy(description = details)

    private fun read(name: String, details: String? = null, addon: String = "AIOStreams", url: String = resolve) =
        StreamReader.read(link(name, details, addon, url)).readiness

    @Test
    fun `every layout AIOStreams has says cached`() {
        for (name in listOf("[RD+] AIOStreams 2160p", "AIOStreams (Instant RD) (2160p)", "[TB⚡] AIOStreams 2160p", "[RD☁⚡] AIOStreams",
            "AIOStreams 🎫 2160p", "   4K     ⚡")) assertEquals(name, Readiness.READY, read(name))
        assertEquals(Readiness.READY, read("2160p", "REMUX\n⚡Ready (RD)"))
    }

    @Test
    fun `every layout AIOStreams has says not cached`() {
        for (name in listOf("[RD download] AIOStreams 2160p", "AIOStreams (RD) (2160p)", "[TB⏳] AIOStreams 2160p", "AIOStreams 🎟 2160p",
            "AIOStreams 🎟️ 2160p", "   4K     ⏳")) assertEquals(name, Readiness.NEEDS_DOWNLOAD, read(name))
        assertEquals(Readiness.NEEDS_DOWNLOAD, read("2160p", "REMUX\n❌ Not Ready (RD)"))
        assertEquals(Readiness.NEEDS_DOWNLOAD, read("[RD⬇️] Comet 1080p", addon = "Comet"))
    }

    @Test
    fun `a viewer's own layout with the marks alone is read, and without one nothing is claimed`() {
        val cached = "▣ AVC ♬ DD · DTS ♯ 5.1\n◈ 14.1 GB · 14.9 Mbps\n⛉ Source A\n✓ ES · SUB (ES · ES forced)"
        val waiting = "♬ DD · DTS ♯ 5.1\n◈ 35 GB · 37 Mbps ⇄ 2\n⛉ Source B\nES · SUB"
        for (addon in listOf("AIOStreams", "My streams")) {
            assertEquals(addon, Readiness.READY, read("1080P ⚡", cached, addon))
            assertEquals(addon, Readiness.NEEDS_DOWNLOAD, read("1080P ⏳\n(Remux)", waiting, addon))
            assertEquals(addon, Readiness.UNKNOWN, read("1080P\n(Remux)", waiting, addon))
        }
    }

    @Test
    fun `a number on the next line is no age`() {
        assertEquals(Readiness.NEEDS_DOWNLOAD, read("1080P ⏳\n35 GB"))
        assertEquals(Readiness.UNKNOWN, read("1080P ⏳ 5d"))
    }

    @Test
    fun `an unknown layout is not called ready, a plain file link is`() {
        assertEquals(Readiness.UNKNOWN, read("4K | REMUX | HDR"))
        assertEquals(Readiness.UNKNOWN, read("4K | REMUX | HDR", addon = "My streams"))
        assertEquals(Readiness.READY, read("1080p", addon = "Films", url = file))
    }

    @Test
    fun `other texts with those signs are not a download`() {
        assertEquals(Readiness.READY, read("Film The Download 1080p", addon = "Films", url = file))
        assertEquals(Readiness.READY, read("1080p", "Posted ⏳ 5d, download speed good", addon = "Films", url = file))
        assertEquals(Readiness.UNKNOWN, read("4K ⏳ 5d", "Download 20 GB"))
        assertEquals(Readiness.UNKNOWN, read("1080p", "❌ Not Ready 💻 Web Link", url = file))
        assertEquals(Readiness.UNKNOWN, read("AIOStreams 🎟 1080p", url = file))
    }

    @Test
    fun `a web add-on that names its links download is ready`() {
        for (name in listOf("[Download] 1080p", "[Direct download] 1080p", "[⬇️ 1080p] Films", "⬇ 1080p", "⏳ Films")) {
            assertEquals(name, Readiness.READY, read(name, addon = "Films", url = file))
        }
        assertEquals(Readiness.NEEDS_DOWNLOAD, read("[RD download] Torrentio 4k", addon = "Torrentio", url = file))
    }

    @Test
    fun `a link Arc made itself stays ready`() {
        assertEquals(Readiness.READY, StreamReader.read(link("[RD download] Film").copy(debridResolved = true)).readiness)
    }

    @Test
    fun `an uncached copy no longer passes for an instant one`() {
        assertTrue(StreamQualityRank.startsAtOnce(link("AIOStreams (Instant RD)")))
        assertFalse(StreamQualityRank.startsAtOnce(link("AIOStreams (RD)")))
        assertFalse(StreamQualityRank.startsAtOnce(link("2160p", "❌ Not Ready (RD)")))
    }

    private fun rules(priority: SourcePriority? = null, choices: Map<Trait, Choice> = emptyMap()) = StreamRules(
        style = ViewingStyle.HOME_CINEMA, choices = StylePresets.defaultChoices(ViewingStyle.HOME_CINEMA) + choices,
        autoPlay = AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM), sourcePriority = priority
    )

    private fun sized(tag: String, release: String, gb: Double, addon: String = "AIOStreams") =
        stream("$tag $addon\n$release", addon = addon, sizeBytes = (gb * GB).toLong(), cache = null, url = "https://aio.test/playback/${release.hashCode()}-$addon")

    @Test
    fun `a cached 4K remux just under the usual size comes before an uncached 1080p one`() {
        val hd = sized("[RD download]", "Film.2016.1080p.BluRay.REMUX.AVC.DTS-HD.MA.5.1-AAA", 29.6)
        val uhd = sized("[RD+]", "Film.2016.2160p.BluRay.REMUX.HEVC.DTS.5.1-BBB", 20.1)
        val list = StreamChoice.rank(listOf(hd, uhd), rules(), runtimeMs = twoHours)
        assertEquals(uhd, list.shown.first().stream)
        assertTrue(list.shown.first().reasons.none { it.kind == ReasonKind.SMALL_FOR_LABEL })
    }

    @Test
    fun `a source that doesn't say still holds its place in source priority`() {
        val first = sized("4K", "Film.2016.1080p.WEB-DL.DDP5.1.H.264-AAA", 7.0)
        val second = sized("[RD+]", "Film.2016.2160p.BluRay.REMUX.HEVC.TrueHD.7.1-BBB", 60.0, addon = "Torrentio")
        val order = SourcePriority(listOf(SourceKey(SourceKind.ADDON, "AIOStreams"), SourceKey(SourceKind.ADDON, "Torrentio")))
        val picked = StreamChoice.pick(StreamChoice.rank(listOf(second, first), rules(order), runtimeMs = twoHours), rules(order), Purpose.AUTO_PLAY)
        assertEquals(first, picked?.stream)
        val waiting = sized("[RD download]", "Film.2016.1080p.WEB-DL.DDP5.1.H.264-AAA", 7.0)
        val other = StreamChoice.pick(StreamChoice.rank(listOf(second, waiting), rules(order), runtimeMs = twoHours), rules(order), Purpose.AUTO_PLAY)
        assertEquals(second, other?.stream)
    }

    @Test
    fun `must be ready leaves out known downloads only`() {
        val must = rules(choices = mapOf(Trait.ReadyToPlay to Choice.MUST))
        val unsaid = sized("4K", "Film.2016.2160p.WEB-DL.DDP5.1.H.265-AAA", 20.0)
        val ready = sized("[RD+]", "Film.2016.2160p.WEB-DL.DDP5.1.H.265-BBB", 21.0)
        val waiting = sized("[RD download]", "Film.2016.2160p.WEB-DL.DDP5.1.H.265-CCC", 22.0)
        val shown = StreamChoice.rank(listOf(unsaid, ready, waiting), must, runtimeMs = twoHours).streams
        assertEquals(setOf(unsaid, ready), shown.toSet())
    }

    @Test
    fun `of the same release the ready copy leads, then the one that doesn't say`() {
        val release = "Film.2016.2160p.WEB-DL.DDP5.1.H.265-AAA"
        val waiting = sized("[RD download]", release, 20.0, addon = "One")
        val unsaid = sized("4K", release, 20.0, addon = "Two")
        val ready = sized("[RD+]", release, 20.0, addon = "Three")
        assertEquals(unsaid, StreamChoice.rank(listOf(waiting, unsaid), rules(), runtimeMs = twoHours).shown.single().stream)
        assertEquals(ready, StreamChoice.rank(listOf(waiting, unsaid, ready), rules(), runtimeMs = twoHours).shown.single().stream)
    }
}
