package com.nuvio.tv.core.player

import com.nuvio.tv.core.debrid.DirectDebridStreamFilter
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.domain.model.StreamDebridCacheState
import com.nuvio.tv.domain.model.StreamDebridCacheStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class StreamQualityRankTrashTest {

    @Test
    fun `preferred group ladder orders remux tiers`() {
        val tier3 = stream("Movie.2023.2160p.UHD.BluRay.REMUX.TrueHD.7.1-NTb.mkv")
        val tier2 = stream("Movie.2023.2160p.UHD.BluRay.REMUX.TrueHD.7.1-playBD.mkv")
        val tier1 = stream("Movie.2023.2160p.UHD.BluRay.REMUX.TrueHD.7.1-FraMeSToR.mkv")
        val untiered = stream("Movie.2023.2160p.UHD.BluRay.REMUX.TrueHD.7.1-RANDOMGRP.mkv")

        val ranked = StreamQualityRank.rank(listOf(untiered, tier3, tier2, tier1))

        assertEquals(listOf(tier1, tier2, tier3, untiered), ranked)
    }

    @Test
    fun `excluded groups are dropped even at higher resolution`() {
        val junk4k = stream("Movie.2023.2160p.BluRay.x265-aXXo.mkv")
        val goodWeb = stream("Movie.2023.1080p.WEB-DL.DDP5.1-FLUX.mkv")

        val ranked = StreamQualityRank.rank(listOf(junk4k, goodWeb))

        assertEquals(listOf(goodWeb), ranked)
    }

    @Test
    fun `all-excluded pool falls back to unfiltered ranking`() {
        val better = stream("Movie.2023.1080p.WEBRip.x264-FGT.mkv")
        val worse = stream("Movie.2023.720p.HDTV.x264-aXXo.mkv")

        val ranked = StreamQualityRank.rank(listOf(worse, better))

        assertEquals(2, ranked.size)
        assertEquals(better, ranked.first())
    }

    @Test
    fun `mkv outranks mp4 on otherwise equal streams`() {
        val mp4 = stream(name = "Movie 2160p WEB-DL DDP5.1", url = "https://example.com/a.mp4")
        val mkv = stream(name = "Movie 2160p WEB-DL DDP5.1", url = "https://example.com/a.mkv")

        val ranked = StreamQualityRank.rank(listOf(mp4, mkv))

        assertEquals(mkv, ranked.first())
    }

    @Test
    fun `release group extraction handles compound names and mid-name hyphens`() {
        assertEquals(
            "FLUX",
            DirectDebridStreamFilter.releaseGroupFromText("Movie.2023.2160p.WEB-DL.DDP5.1.Atmos-FLUX.mkv")
        )
        assertEquals(
            "D-Z0N3",
            DirectDebridStreamFilter.releaseGroupFromText("Movie.2010.1080p.BluRay.DTS.x264-D-Z0N3.mkv")
        )
        assertEquals(
            "YIFY",
            DirectDebridStreamFilter.releaseGroupFromText("Movie.2023.1080p.BluRay.x264-YIFY.mkv")
        )
        assertEquals(
            "",
            DirectDebridStreamFilter.releaseGroupFromText("Movie.2008.2160p.WEB-DL")
        )
    }

    @Test
    fun `episode titles after a spaced dash are not read as the group`() {
        assertEquals(
            "",
            DirectDebridStreamFilter.releaseGroupFromText("Fargo - S01E01 - The Crocodile's Dilemma.mkv")
        )
        assertEquals(
            "",
            DirectDebridStreamFilter.releaseGroupFromText(
                "Fargo (2014) - S01E01 - The Crocodile's Dilemma [WEBDL-2160p][AV1][EAC3 5.1].mkv"
            )
        )
        assertEquals(
            "",
            DirectDebridStreamFilter.releaseGroupFromText("Fargo S01E01 2160p AV1 5.1 - The Tavern")
        )
        assertEquals(
            "",
            DirectDebridStreamFilter.releaseGroupFromText("Fargo.S01E01.2160p.WEB.AV1-The.mkv")
        )
        assertEquals(
            "FLUX",
            DirectDebridStreamFilter.releaseGroupFromText("Fargo.S01E01.The.Crocodiles.Dilemma.2160p.WEB-DL.DDP5.1.AV1-FLUX.mkv")
        )
        assertEquals(
            "NTb",
            DirectDebridStreamFilter.releaseGroupFromText("Fargo - S01E01 - The Crocodile's Dilemma 2160p AV1-NTb.mkv")
        )
        assertEquals(
            "TheEqualizer",
            DirectDebridStreamFilter.releaseGroupFromText("Fargo.S01E01.2160p.WEB.AV1-TheEqualizer.mkv")
        )
    }

    @Test
    fun `a season pack episode file falls through to the torrent name group`() {
        val stream = stream(filename = "Fargo - S01E01 - The Crocodile's Dilemma.mkv", name = "Torrentio\n4k")
            .copy(title = "Fargo.S01.2160p.WEB-DL.AV1-FLUX")

        assertEquals("FLUX", DirectDebridStreamFilter.releaseGroupOf(stream))
    }

    @Test
    fun `a usenet release gives way to a debrid copy of the same release`() {
        val usenet = usenet("Movie.2023.2160p.UHD.BluRay.REMUX.DV.HDR.TrueHD.7.1-FraMeSToR", 66_000_000_000L)
        val debrid = stream("Movie.2023.2160p.UHD.BluRay.REMUX.DV.HDR.TrueHD.7.1-FraMeSToR.mkv")

        assertEquals(debrid, StreamQualityRank.rank(listOf(usenet, debrid)).first())
    }

    @Test
    fun `the same release worded differently by usenet and an add-on is one release`() {
        val file = "The.Naked.Gun.2025.Hybrid.2160p.UHD.Blu-ray.Remux.DV.HDR10P.HEVC.TrueHD.Atmos.7.1-CiNEPHiLES"
        val usenet = usenet(file, 46_039_599_314L).copy(name = "4K Remux • DV HDR • HEVC • T1")
        val debrid = stream("$file.mkv", name = "[TB ⚡]  Debridio 4k DV|HDR10  REMUX").copy(title = "$file.mkv")

        assertEquals(true, StreamQualityRank.sameRelease(usenet, debrid))
        assertEquals(debrid, StreamQualityRank.rank(listOf(usenet, debrid)).first())
    }

    @Test
    fun `dolby vision and plain hdr copies are not one release`() {
        val dv = usenet("Movie.2023.2160p.UHD.BluRay.REMUX.DV.HDR.HEVC.TrueHD.7.1-FraMeSToR", 66_000_000_000L)
        val hdr = stream("Movie.2023.2160p.UHD.BluRay.REMUX.HDR.HEVC.TrueHD.7.1-FraMeSToR.mkv")

        assertEquals(false, StreamQualityRank.sameRelease(dv, hdr))
    }

    @Test
    fun `same release as a torrent leaves usenet first`() {
        val name = "Movie.2023.2160p.UHD.BluRay.REMUX.DV.HDR.TrueHD.7.1-FraMeSToR"
        val usenet = usenet(name, 66_000_000_000L)
        val torrent = stream("$name.mkv", url = null).copy(infoHash = "a".repeat(40))

        assertEquals(usenet, StreamQualityRank.rank(listOf(usenet, torrent)).first())
    }

    @Test
    fun `same release on debrid but not cached leaves usenet first`() {
        val name = "Movie.2023.2160p.UHD.BluRay.REMUX.DV.HDR.TrueHD.7.1-FraMeSToR"
        val usenet = usenet(name, 66_000_000_000L)
        val notCached = stream("$name.mkv").copy(
            debridCacheStatus = StreamDebridCacheStatus("realdebrid", "Real-Debrid", StreamDebridCacheState.NOT_CACHED)
        )
        val marked = stream("$name.mkv", name = "[RD download] Torrentio 4k")

        assertEquals(usenet, StreamQualityRank.rank(listOf(usenet, notCached)).first())
        assertEquals(usenet, StreamQualityRank.rank(listOf(usenet, marked)).first())
    }

    @Test
    fun `a usenet release keeps the top over another group's debrid copy`() {
        val usenet = usenet("Movie.2023.2160p.UHD.BluRay.REMUX.DV.HDR.TrueHD.7.1-GRPONE", 66_000_000_000L)
        val other = stream("Movie.2023.2160p.UHD.BluRay.REMUX.DV.HDR.TrueHD.7.1-GRPTWO.mkv")

        assertEquals(usenet, StreamQualityRank.rank(listOf(other, usenet)).first())
    }

    @Test
    fun `a better usenet release keeps the top over a lesser copy of its group`() {
        val usenet = usenet("Movie.2023.2160p.UHD.BluRay.REMUX.DV.HDR.TrueHD.Atmos.7.1-FraMeSToR", 66_000_000_000L)
        val lesser = stream("Movie.2023.1080p.BluRay.REMUX.TrueHD.7.1-FraMeSToR.mkv")

        assertEquals(usenet, StreamQualityRank.rank(listOf(lesser, usenet)).first())
    }

    @Test
    fun `a pick is kept with its reason for a later report`() {
        com.nuvio.tv.data.repository.ArcStreamPicks.clear()
        val usenet = usenet("Movie.2023.2160p.UHD.BluRay.REMUX.DV.HDR.TrueHD.7.1-GRPONE", 66_000_000_000L)
        val other = stream("Movie.2023.2160p.UHD.BluRay.REMUX.DV.HDR.TrueHD.7.1-GRPTWO.mkv")

        StreamQualityRank.rank(listOf(other, usenet))

        val lines = com.nuvio.tv.data.repository.ArcStreamPicks.lines()
        assertEquals(3, lines.size)
        assertEquals(true, " pick decidedBy=" in lines[0])
        assertEquals(true, lines[1].startsWith("winner [usenet "))
        assertEquals(true, lines[2].startsWith("runner-up [addon "))
        com.nuvio.tv.data.repository.ArcStreamPicks.clear()
    }

    @Test
    fun `the pick reason names the first fact that differs`() {
        val prefs = com.nuvio.tv.domain.model.DebridStreamPreferences()
        val uhd = DirectDebridStreamFilter.factsFor(
            stream("Movie.2023.2160p.UHD.BluRay.REMUX.TrueHD.7.1-FraMeSToR.mkv"), prefs)
        val plain = DirectDebridStreamFilter.factsFor(
            stream("Movie.2023.1080p.BluRay.REMUX.TrueHD.7.1-FraMeSToR.mkv"), prefs)

        assertEquals(true, StreamQualityRank.decidedBy(uhd, plain, 1, 1).startsWith("resolution("))
        assertEquals("order", StreamQualityRank.decidedBy(plain, plain, 1, 1))
    }

    private fun usenet(title: String, size: Long): Stream = Stream(
        name = "4K Remux",
        title = "$title\n${size / 1_000_000_000L} GB",
        description = null,
        url = null,
        ytId = null,
        infoHash = null,
        fileIdx = null,
        externalUrl = null,
        behaviorHints = StreamBehaviorHints(
            notWebReady = null,
            bingeGroup = null,
            countryWhitelist = null,
            proxyHeaders = null,
            filename = "$title.mkv",
            videoSize = size
        ),
        addonName = "Built-in Usenet",
        addonLogo = null,
        nzbUrl = "https://indexer.example/nzb/1"
    )

    private fun stream(
        filename: String? = null,
        name: String? = null,
        url: String? = "https://example.com/stream"
    ): Stream = Stream(
        name = name ?: filename,
        title = null,
        description = null,
        url = url,
        ytId = null,
        infoHash = null,
        fileIdx = null,
        externalUrl = null,
        behaviorHints = StreamBehaviorHints(
            notWebReady = null,
            bingeGroup = null,
            countryWhitelist = null,
            proxyHeaders = null,
            filename = filename
        ),
        addonName = "TestAddon",
        addonLogo = null
    )
}
