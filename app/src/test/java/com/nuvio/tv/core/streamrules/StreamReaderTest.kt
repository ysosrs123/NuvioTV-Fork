package com.nuvio.tv.core.streamrules

import com.nuvio.tv.core.streamrules.StreamRulesFixtures.GB
import com.nuvio.tv.core.streamrules.StreamRulesFixtures.stream
import com.nuvio.tv.domain.model.StreamDebridCacheState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamReaderTest {

    @Test
    fun `reads the codecs the Quality rules could not tell apart`() {
        assertEquals(VideoCodec.VC1, StreamReader.read(stream("Film.1999.1080p.BluRay.REMUX.VC-1.DTS-HD.MA.5.1-GRP")).videoCodec)
        assertEquals(VideoCodec.HEVC, StreamReader.read(stream("Film.2016.2160p.WEB-DL.DDP5.1.Atmos.H.265-FLUX")).videoCodec)
        assertEquals(VideoCodec.AVC, StreamReader.read(stream("Film.2016.1080p.WEB-DL.DDP5.1.H.264-FLUX")).videoCodec)
        assertEquals(VideoCodec.VP9, StreamReader.read(stream("Film.2020.2160p.WEBRip.VP9.Opus-GRP")).videoCodec)
        assertEquals(VideoCodec.MPEG2, StreamReader.read(stream("Film.1990.1080i.BluRay.REMUX.MPEG-2.DD5.1-GRP")).videoCodec)
        val hi10p = StreamReader.read(stream("Show.S01E01.1080p.BluRay.10bit.x264.FLAC-GRP"))
        assertEquals(VideoCodec.AVC, hi10p.videoCodec)
        assertTrue(hi10p.hi10p)
    }

    @Test
    fun `reads interlaced, frame rate and the file kinds a viewer can rule out`() {
        assertTrue(StreamReader.read(stream("Film.1990.1080i.BluRay.REMUX.MPEG-2.DD5.1-GRP")).interlaced)
        assertTrue(StreamReader.read(stream("Match.2024.2160p.60fps.WEB-DL.HEVC-GRP")).highFrameRate)
        assertTrue(StreamFlag.SAMPLE in StreamReader.read(stream("Film.2016.1080p.WEB-DL.H.264-GRP.sample.mkv")).flags)
        assertTrue(StreamFlag.DISC_IMAGE in StreamReader.read(stream("Film.2016.COMPLETE.BLURAY.BDMV-GRP")).flags)
        assertTrue(StreamFlag.IMAX in StreamReader.read(stream("Film.2016.IMAX.2160p.WEB-DL.DV.HEVC-GRP")).flags)
        assertTrue(StreamFlag.THREE_D in StreamReader.read(stream("Film.2016.1080p.BluRay.3D.H-SBS.x264-GRP")).flags)
    }

    @Test
    fun `keeps every listed audio track and tells DD+ from DD`() {
        val remux = StreamReader.read(stream("Film.2016.2160p.BluRay.REMUX.HEVC.TrueHD.Atmos.7.1.AC3.5.1-GRP"))
        assertTrue(AudioFormat.TRUEHD in remux.audio)
        assertTrue(AudioFormat.ATMOS in remux.audio)
        assertTrue(AudioFormat.DD in remux.audio)
        assertTrue(remux.lossless)
        assertTrue(remux.hasCoreTrack)
        val web = StreamReader.read(stream("Film.2016.2160p.WEB-DL.DDP5.1.Atmos.H.265-FLUX"))
        assertTrue(AudioFormat.DDP in web.audio)
        assertFalse(AudioFormat.DD in web.audio)
        assertEquals(5.1f, web.channels)
    }

    @Test
    fun `reads a sound format joined to its layout, and E-AC3 as DD+`() {
        fun sound(name: String) = StreamReader.read(stream(name)).audio
        assertEquals(setOf(AudioFormat.DD), sound("Film.2016.1080p.WEB-DL.DD5.1.H.264-GRP"))
        assertEquals(setOf(AudioFormat.DD), sound("Film 2016 1080p BluRay AC-3 5.1"))
        assertEquals(setOf(AudioFormat.DDP), sound("Film.2016.1080p.WEB-DL.DD+5.1.H.264-GRP"))
        assertEquals(setOf(AudioFormat.DDP), sound("Film.2016.1080p.WEB-DL.DDP5.1.H.264-GRP"))
        for (name in listOf("EAC3.5.1", "E-AC3 5.1", "E-AC-3 5.1", "EAC35.1")) assertEquals(name, setOf(AudioFormat.DDP), sound("Film.2016.1080p.WEB.$name-GRP"))
        assertEquals(setOf(AudioFormat.DDP, AudioFormat.DD), sound("Film.2016.1080p.BluRay.EAC3.5.1.AC3.2.0-GRP"))
        assertEquals(setOf(AudioFormat.AAC), sound("Film.2016.1080p.WEBRip.AAC2.0-GRP"))
        assertEquals(setOf(AudioFormat.FLAC), sound("Film.2016.1080p.BluRay.FLAC2.0-GRP"))
        assertEquals(setOf(AudioFormat.DTS), sound("Film.2016.1080p.BluRay.DTS5.1-GRP"))
        assertEquals(emptySet<AudioFormat>(), sound("Film.2016.1080p.BluRay.x264-DDR"))
    }

    @Test
    fun `splits Dolby Vision only from Dolby Vision with HDR10`() {
        assertEquals(setOf(HdrFormat.DV_HDR10, HdrFormat.HDR10), StreamReader.read(stream("Film.2160p.WEB-DL.DV.HDR10.H.265-GRP")).hdr)
        assertEquals(setOf(HdrFormat.DV_ONLY), StreamReader.read(stream("Film.2160p.WEB-DL.DV.H.265-GRP")).hdr)
        assertTrue(HdrFormat.HDR10_PLUS in StreamReader.read(stream("Film.2160p.WEB-DL.HDR10+.H.265-GRP")).hdr)
        assertTrue(StreamReader.read(stream("Film.1080p.WEB-DL.H.264-GRP")).isSdr)
    }

    @Test
    fun `knows what is ready to play and where a stream came from`() {
        assertEquals(Readiness.READY, StreamReader.read(stream("Film.1080p.WEB-DL")).readiness)
        assertEquals(Readiness.NEEDS_DOWNLOAD, StreamReader.read(stream("Film.1080p.WEB-DL", cache = StreamDebridCacheState.NOT_CACHED)).readiness)
        val server = StreamReader.read(stream("Film 1080p", addon = "Plex", server = true))
        assertEquals(Readiness.READY, server.readiness)
        assertEquals(SourceKind.MEDIA_SERVER, server.origin.kind)
        val version = stream("Film 2160p", addon = "Plex 4K version", server = true)
        val sameServer = version.copy(addonName = "Plex 1080p version")
        assertEquals(StreamReader.read(version).origin, StreamReader.read(sameServer).origin)
        val usenetFromAddon = StreamReader.read(stream("Film.1080p", addon = "AIOStreams", url = null).copy(nzbUrl = "https://indexer.test/x.nzb"))
        assertEquals(SourceKey(SourceKind.ADDON, "AIOStreams"), usenetFromAddon.origin)
        assertEquals(SourceKind.USENET, StreamReader.read(stream("Film.1080p", addon = "Built-in Usenet").copy(builtInUsenetRank = 0)).origin.kind)
        assertEquals(SourceKey(SourceKind.ADDON, "Torrentio"), StreamReader.read(stream("Film.1080p", addon = "Torrentio")).origin)
    }

    @Test
    fun `works out the bitrate from the size and the runtime`() {
        val traits = StreamReader.read(stream("Film.1080p.WEB-DL", sizeBytes = 9 * GB), runtimeMs = 2L * 60 * 60 * 1000)
        assertEquals(10.0, traits.bitrateMbps!!, 0.01)
    }

    @Test
    fun `plain words match whole words without regex`() {
        assertTrue(PlainWords.matches("Director's Cut", "Film.2016.Directors.Cut.1080p"))
        assertTrue(PlainWords.matches("dubbed", "Film.2016.DUBBED.1080p"))
        assertFalse(PlainWords.matches("HC", "Hitchcock.1960.1080p"))
        assertFalse(PlainWords.matches("", "anything"))
    }

    @Test
    fun `an expert pattern that runs out of time is refused on save and dropped after three time-outs`() {
        val saved = Patterns.budgetNanos
        try {
            assertFalse(Patterns.usable("x".repeat(Patterns.MAX_LENGTH + 1)))
            assertFalse(Patterns.usable("([unclosed"))
            Patterns.budgetNanos = -1
            assertFalse(Patterns.usable("\\bslow-on-save\\b"))
            Patterns.budgetNanos = saved
            val pattern = "\\bstrikes\\b"
            assertTrue(Patterns.usable(pattern))
            assertTrue(Patterns.matches(pattern, "film.strikes.1080p"))
            Patterns.budgetNanos = -1
            repeat(2) { assertFalse(Patterns.matches(pattern, "film.strikes.1080p")) }
            Patterns.budgetNanos = saved
            assertTrue(Patterns.matches(pattern, "film.strikes.1080p"))
            Patterns.budgetNanos = -1
            assertFalse(Patterns.matches(pattern, "film.strikes.1080p"))
            Patterns.budgetNanos = saved
            assertFalse(Patterns.matches(pattern, "film.strikes.1080p"))
            assertTrue(Patterns.matches("\\bflux\\b", "film.2016.web-dl-flux"))
        } finally {
            Patterns.budgetNanos = saved
        }
    }

    @Test
    fun `pattern shapes that can backtrack without end are refused before they run`() {
        for (bad in listOf("(a+)+\$", "(\\w*)*x", "(a|aa)+", "(x+x+)+y", "(\\d{1,3})+z", "(a)\\1", "(?<=a)b")) {
            assertTrue(bad, Patterns.risky(bad))
            assertFalse(bad, Patterns.usable(bad))
        }
        for (good in listOf("\\bflux\\b", "remux|web-?dl", "\\b(dubbed|dub)\\b", "s\\d{2}e\\d{2}", "(1080p|2160p) web")) {
            assertFalse(good, Patterns.risky(good))
            assertTrue(good, Patterns.usable(good))
        }
    }

    @Test
    fun `a stated line count wins over UHD or 4K in the name`() {
        val name = "Top Gun Maverick 2022 IMAX Hybrid 1080p UHD BluRay DDP7 1 Atmos DV HDR10P x265-HiDt"
        assertEquals(1080, StreamReader.read(StreamRulesFixtures.stream(name)).resolution)
        assertEquals(720, StreamReader.read(StreamRulesFixtures.stream("Film 4K Remaster 720p WEB-DL-GRP")).resolution)
        assertEquals(2160, StreamReader.read(StreamRulesFixtures.stream("Film UHD BluRay REMUX HEVC-GRP")).resolution)
        assertEquals(2160, StreamReader.read(StreamRulesFixtures.stream("Film 4K HDR WEB-DL-GRP")).resolution)
    }
}
