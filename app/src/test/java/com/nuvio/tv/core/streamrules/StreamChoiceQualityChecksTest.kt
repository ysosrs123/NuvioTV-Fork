package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.streamrules.StreamRulesFixtures.GB
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.stream
import com.nuvio.tv.data.local.StreamAutoPlayMode
import com.nuvio.tv.domain.model.StreamClientResolve
import com.nuvio.tv.domain.model.StreamDebridCacheState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamChoiceQualityChecksTest {
    private val twoHours = 2L * 60 * 60 * 1000
    private fun rules(style: ViewingStyle) = StreamRules(style = style, choices = StylePresets.defaultChoices(style),
        autoPlay = AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM))

    @Test
    fun `a 4K remux far too small for its label is pushed down and says why`() {
        val fake = stream("Film.2016.2160p.BluRay.REMUX.HEVC.TrueHD.7.1-SomeGrp", sizeBytes = 8 * GB)
        val real = stream("Film.2016.2160p.BluRay.REMUX.HEVC.TrueHD.7.1-OtherGrp", sizeBytes = 60 * GB)
        val list = StreamChoice.rank(listOf(fake, real), rules(ViewingStyle.HOME_CINEMA), runtimeMs = twoHours)
        assertEquals(real, list.shown.first().stream)
        assertTrue(list.shown.first { it.stream == fake }.reasons.any { it.kind == ReasonKind.SMALL_FOR_LABEL })
    }

    @Test
    fun `doubtful streams stay as fallbacks when good ones are few, and move to the hidden row when there are plenty`() {
        val fake = stream("Film.2016.1080p.BluRay.x264-SomeGrp", sizeBytes = 1 * GB)
        val few = (1..3).map { stream("Film.2016.1080p.WEB-DL.H.264-Grp$it", sizeBytes = 6 * GB) }
        assertTrue(StreamChoice.rank(few + fake, rules(ViewingStyle.HD_1080), runtimeMs = twoHours).shown.any { it.stream == fake })
        val many = (1..12).map { stream("Film.2016.1080p.WEB-DL.H.264-Grp$it", sizeBytes = 6 * GB) }
        val list = StreamChoice.rank(many + fake, rules(ViewingStyle.HD_1080), runtimeMs = twoHours)
        assertTrue(list.shown.none { it.stream == fake })
        assertTrue(list.hidden.any { it.stream == fake && it.reasons.any { r -> r.kind == ReasonKind.SMALL_FOR_LABEL } })
    }

    @Test
    fun `the smaller it is for its label the more it loses, and a near miss is never hidden`() {
        fun remux(mbps: Double) = stream("Film.2016.2160p.BluRay.REMUX.HEVC.TrueHD.7.1-SomeGrp", sizeBytes = (mbps * 900_000_000L).toLong())
        fun score(mbps: Double) = StreamChoice.rank(listOf(remux(mbps)), rules(ViewingStyle.HOME_CINEMA), runtimeMs = twoHours).shown.single()
        val full = score(25.1).score
        assertEquals(full, score(24.9).score, 0.3)
        assertEquals(full - 10, score(20.0).score, 0.1)
        assertEquals(full - 20, score(14.9).score, 0.1)
        assertEquals(full - 20, score(5.0).score, 0.1)
        assertTrue(score(22.3).reasons.none { it.kind == ReasonKind.SMALL_FOR_LABEL })
        assertTrue(score(18.0).reasons.any { it.kind == ReasonKind.SMALL_FOR_LABEL })
        val many = (1..12).map { stream("Film.2016.2160p.WEB-DL.H.265-Grp$it", sizeBytes = 20 * GB) }
        fun hidden(mbps: Double) = remux(mbps).let { r -> StreamChoice.rank(many + r, rules(ViewingStyle.HOME_CINEMA), runtimeMs = twoHours).hidden.any { it.stream == r } }
        assertTrue(!hidden(22.3) && !hidden(15.1))
        assertTrue(hidden(14.9))
    }

    @Test
    fun `an uncached Real-Debrid web release is pushed down, a cached one is not`() {
        fun rd(cached: Boolean) = stream("Film.2016.1080p.WEB-DL.DDP5.1.H.264-GRP", sizeBytes = 6 * GB, cache = null).copy(
            clientResolve = StreamClientResolve(
                type = "debrid", infoHash = null, fileIdx = null, magnetUri = null, sources = null, torrentName = null,
                filename = null, mediaType = null, mediaId = null, mediaOnlyId = null, title = null, season = null,
                episode = null, service = "realdebrid", serviceIndex = null, serviceExtension = null, isCached = cached
            )
        )
        val uncached = StreamChoice.rank(listOf(rd(false)), rules(ViewingStyle.HD_1080), runtimeMs = twoHours).shown.first()
        assertTrue(uncached.reasons.any { it.kind == ReasonKind.DEBRID_MAY_REFUSE })
        val cached = StreamChoice.rank(listOf(rd(true)), rules(ViewingStyle.HD_1080), runtimeMs = twoHours).shown.first()
        assertTrue(cached.reasons.none { it.kind == ReasonKind.DEBRID_MAY_REFUSE })
    }

    @Test
    fun `a pack of the season still airing goes to the hidden row, an episode stays`() {
        val pack = stream("Show.S03.1080p.WEB-DL.DDP5.1.H.264-GRP", sizeBytes = 20 * GB)
        val episode = stream("Show.S03E05.1080p.WEB-DL.DDP5.1.H.264-GRP", sizeBytes = 2 * GB)
        val oldPack = stream("Show.S02.1080p.WEB-DL.DDP5.1.H.264-GRP", sizeBytes = 20 * GB)
        val list = StreamChoice.rank(listOf(pack, episode, oldPack), rules(ViewingStyle.HD_1080), runtimeMs = twoHours, airingSeason = 3)
        assertTrue(list.hidden.any { it.stream == pack && it.reasons.any { r -> r.kind == ReasonKind.INCOMPLETE_PACK } })
        assertTrue(list.shown.any { it.stream == episode } && list.shown.any { it.stream == oldPack })
    }

    @Test
    fun `with no 4K remux or trusted 4K encode, an unknown 4K Blu-ray encode is pushed down in Home cinema`() {
        val unknown4k = stream("Film.2016.2160p.BluRay.x265.HDR10.DTS-HD.MA.5.1-NoName", sizeBytes = 30 * GB)
        val trusted1080 = stream("Film.2016.1080p.BluRay.REMUX.AVC.DTS-HD.MA.5.1-FraMeSToR", sizeBytes = 30 * GB)
        val list = StreamChoice.rank(listOf(unknown4k, trusted1080), rules(ViewingStyle.HOME_CINEMA), runtimeMs = twoHours)
        assertTrue(list.shown.first { it.stream == unknown4k }.reasons.any { it.kind == ReasonKind.UNTRUSTED_4K_ENCODE })
    }

    private val receiver = DeviceFacts(passthrough = setOf(AudioFormat.DTS_HD_MA, AudioFormat.TRUEHD, AudioFormat.DTS, AudioFormat.DDP, AudioFormat.DD), checkedAtMs = 1L)

    private fun score(name: String, mbps: Double?, style: ViewingStyle = ViewingStyle.HOME_CINEMA): RankedStream {
        val stream = stream(name, sizeBytes = mbps?.let { (it * 900_000_000L).toLong() })
        return StreamChoice.rank(listOf(stream), rules(style).copy(device = receiver), runtimeMs = twoHours).shown.single()
    }

    @Test
    fun `a small 4K remux with only streaming sound falls behind a large 4K file with lossless sound`() {
        assertEquals(64.0, score("Film 2016 2160p REMUX DDP HEVC", 25.9).score, 0.1)
        assertEquals(70.0, score("Film 2016 2160p DTS-HD MA HEVC", 106.0).score, 0.1)
        assertEquals(48.0, score("Film 2016 2160p DDP HEVC", 25.9).score, 0.1)
        assertEquals(78.0, score("Film 2016 1080p REMUX DTS-HD MA AVC", 30.0).score, 0.1)
        assertTrue(score("Film 2016 2160p REMUX DDP HEVC", 25.9).reasons.any { it.kind == ReasonKind.SMALL_FOR_LABEL })
    }

    @Test
    fun `a remux keeps its points when the label can be true`() {
        fun lost(name: String, mbps: Double) = score(name, null).score - score(name, mbps).score
        listOf("DD 5.1", "DDP", "AAC").forEach { assertEquals(it, 10.0, lost("Film 2016 2160p REMUX $it HEVC", 30.0), 0.1) }
        listOf("DTS", "DTS-HD MA", "TrueHD", "FLAC", "TrueHD DD 5.1", "DTS DDP", "Atmos", "")
            .forEach { assertEquals(it, 0.0, lost("Film 2016 2160p REMUX $it HEVC", 30.0), 0.1) }
        assertEquals(0.0, lost("Film 2016 2160p REMUX DDP HEVC", 40.1), 0.1)
        assertEquals(0.0, lost("Film 2016 2160p REMUX DDP HEVC", 60.0), 0.1)
        assertEquals(0.0, lost("Film 2016 1080p REMUX DD 5.1 AVC", 17.0), 0.1)
    }

    @Test
    fun `a doubtful 4K remux is never hidden for it, and only Home cinema doubts it`() {
        val doubtful = stream("Film 2016 2160p REMUX DDP HEVC", sizeBytes = (25.9 * 900_000_000L).toLong())
        val many = (1..12).map { stream("Film.2016.2160p.WEB-DL.H.265-Grp$it", sizeBytes = 20 * GB) }
        assertTrue(StreamChoice.rank(many + doubtful, rules(ViewingStyle.HOME_CINEMA), runtimeMs = twoHours).shown.any { it.stream == doubtful })
        val name = "Film 2016 2160p REMUX DDP HEVC"
        assertEquals(score(name, null, ViewingStyle.RECOMMENDED).score, score(name, 25.9, ViewingStyle.RECOMMENDED).score, 0.1)
    }
}
