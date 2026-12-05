package com.nuvio.tv.core.streams

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import org.junit.Assert.assertEquals
import org.junit.Test

class ServerChannelBadgeTest {
    private val filters = StreamBadgeMatcher.compile(
        StreamBadgeRules(
            imports = listOf(
                StreamBadgeImport(
                    sourceUrl = "https://badges.example/pack.json",
                    filters = listOf(
                        StreamBadgeFilter(name = "Remux", pattern = "(?i)\\bREMUX\\b", imageURL = "https://badges.example/remux.png"),
                        StreamBadgeFilter(name = "DV", pattern = "\\bDV\\b", imageURL = "https://badges.example/dv.png"),
                        StreamBadgeFilter(name = "DV P8", pattern = "(?i)\\bP8(?:\\.1)?\\b", imageURL = "https://badges.example/p8.png"),
                        StreamBadgeFilter(name = "DTS-HD MA", pattern = "(?i)DTS-HD[ .]MA", imageURL = "https://badges.example/dtshdma.png"),
                        StreamBadgeFilter(name = "7.1", pattern = "\\b7[ .]1\\b", imageURL = "https://badges.example/71.png"),
                        StreamBadgeFilter(name = "5.1", pattern = "\\b5[ .]1\\b", imageURL = "https://badges.example/51.png")
                    )
                )
            )
        )
    )

    private val file = "The.Dark.Knight.Rises.2012.2160p.UHD.BluRay.DV.P8.1.DTS-HD.MA.7.1.REMUX.mkv"

    private fun serverStream(channels: String?, description: String) = Stream(
        name = "Silo · 2160p",
        title = null,
        description = description,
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
            filename = file
        ),
        addonName = "Silo · BlackoutVault",
        addonLogo = null,
        serverAudioChannels = channels
    )

    @Test
    fun serverChannelsWinOverTheFileName() {
        val clean = serverStream("5.1", "HEVC • DV P8.1\nen DTS-HD MA 5.1\nMKV • 60 Mbps • 52.0 GB • BlackoutVault")
        val full = serverStream("5.1", "$file\nHEVC • DV P8.1 | en DTS-HD MA 5.1\n52.0 GB • 60 Mbps • MKV • BlackoutVault")
        val expected = listOf("Remux", "DV", "DV P8", "DTS-HD MA", "5.1")
        assertEquals(expected, StreamBadgeMatcher.matchedBadges(clean, filters).map { it.name })
        assertEquals(expected, StreamBadgeMatcher.matchedBadges(full, filters).map { it.name })
    }

    @Test
    fun serverChannelsAreAddedWhenNoTextNamesThem() {
        val stream = serverStream("5.1", "HEVC").copy(behaviorHints = null)
        assertEquals(listOf("5.1"), StreamBadgeMatcher.matchedBadges(stream, filters).map { it.name })
    }

    @Test
    fun fileNameFillsInWhenTheServerGivesNoChannels() {
        val stream = serverStream(null, "HEVC • DV P8.1\nen DTS-HD MA\nMKV")
        assertEquals(
            listOf("Remux", "DV", "DV P8", "DTS-HD MA", "7.1"),
            StreamBadgeMatcher.matchedBadges(stream, filters).map { it.name }
        )
    }

    @Test
    fun replacesReleaseChannelTokensOnly() {
        fun rewrite(text: String, layout: String = "5.1") = StreamBadgeMatcher.serverChannelTokens(text, layout)
        assertEquals("DTS-HD.MA.5.1", rewrite("DTS-HD.MA.7.1"))
        assertEquals("DDP7.1", rewrite("DDP5.1", "7.1"))
        assertEquals("TrueHD Atmos 5.1 DV", rewrite("TrueHD Atmos 7 1 DV"))
        assertEquals("Atmos.5.1.2160p", rewrite("Atmos.7.1.4.2160p"))
        assertEquals("AAC 5.1", rewrite("AAC 6ch"))
        assertEquals("AAC 5.1", rewrite("AAC Stereo"))
        assertEquals("en DTS-HD MA 5.1", rewrite("en DTS-HD MA 5.1"))
        listOf(
            "DV P8.1",
            "DV.P8.1.HEVC",
            "P8.1 HDR10",
            "Dolby Vision Profile 8.1",
            "Movie.S01E05.1080p.H.264",
            "Blade Runner 2049 2160p x265 10bit",
            "Monolith 2160p"
        ).forEach { assertEquals(it, rewrite(it)) }
    }
}
