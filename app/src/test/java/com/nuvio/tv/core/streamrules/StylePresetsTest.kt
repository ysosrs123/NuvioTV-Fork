package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.streamrules.StreamRulesFixtures.GB
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.filmList
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.stream
import com.nuvio.tv.data.local.StreamAutoPlayMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StylePresetsTest {
    private val twoHours = 2L * 60 * 60 * 1000
    private val tv = DeviceFacts(
        hdr = setOf(HdrFormat.DV_ONLY, HdrFormat.DV_HDR10, HdrFormat.HDR10),
        passthrough = setOf(AudioFormat.DDP, AudioFormat.ATMOS, AudioFormat.DD),
        outputChannels = 6, speedMbps = 100.0, checkedAtMs = 1L
    )

    private fun rank(style: ViewingStyle, streams: List<com.nuvio.tv.domain.model.Stream> = filmList(), device: DeviceFacts = tv) =
        StreamChoice.rank(
            streams,
            StreamRules(style = style, choices = StylePresets.defaultChoices(style), autoPlay = AutoPlayRules(mode = StreamAutoPlayMode.FIRST_STREAM), device = device),
            runtimeMs = twoHours
        )

    @Test
    fun `custom has no preset choices`() {
        assertTrue(StylePresets.defaultChoices(ViewingStyle.CUSTOM).isEmpty())
    }

    @Test
    fun `3D and AI upscales are hidden by every style`() {
        val streams = listOf(
            stream("Film.2016.1080p.BluRay.3D.Half-SBS.x264-GRP", sizeBytes = 8 * GB),
            stream("Film.2016.2160p.AI.Upscale.HEVC-GRP", sizeBytes = 10 * GB),
            stream("Film.2016.1080p.WEB-DL.DDP5.1.H.264-FLUX", sizeBytes = 7 * GB)
        )
        for (style in ViewingStyle.entries.filter { it != ViewingStyle.CUSTOM }) {
            val list = rank(style, streams)
            assertEquals(style.name, 1, list.shown.size)
            assertEquals(style.name, 2, list.hidden.count { it.tier == Tier.HIDDEN_BY_STYLE })
        }
    }

    @Test
    fun `data saver never shows remuxes and starts with a small efficient file`() {
        val list = rank(ViewingStyle.DATA_SAVER)
        assertTrue(list.shown.none { it.traits.source == SourceType.REMUX })
        assertTrue(list.shown.first().traits.sizeBytes!! <= 9 * GB)
    }

    @Test
    fun `quick start puts a ready file ahead of one that needs downloading`() {
        val streams = listOf(
            stream("Film.2016.2160p.WEB-DL.DV.HDR10.DDP5.1.H.265-FLUX", sizeBytes = 21 * GB, cache = com.nuvio.tv.domain.model.StreamDebridCacheState.NOT_CACHED),
            stream("Film.2016.1080p.WEB-DL.DDP5.1.H.264-FLUX", sizeBytes = 7 * GB)
        )
        assertEquals(1080, rank(ViewingStyle.QUICK_START, streams).shown.first().traits.resolution)
    }

    @Test
    fun `1080p HD prefers 1080p over 4K at the same source`() {
        assertEquals(1080, rank(ViewingStyle.HD_1080).shown.first().traits.resolution)
    }

    @Test
    fun `low-power device hides Hi10P and keeps the list`() {
        val streams = listOf(
            stream("Show.S01E01.1080p.BluRay.Hi10P.FLAC-GRP", sizeBytes = 2 * GB),
            stream("Show.S01E01.1080p.WEB-DL.AAC2.0.H.264-GRP", sizeBytes = 1 * GB)
        )
        val list = rank(ViewingStyle.LOW_POWER, streams)
        assertFalse(list.shown.any { it.traits.hi10p })
        assertEquals(1, list.shown.size)
    }
}
