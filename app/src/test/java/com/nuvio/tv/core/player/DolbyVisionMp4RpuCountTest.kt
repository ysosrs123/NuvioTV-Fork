package com.nuvio.tv.core.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.extractor.*
import io.mockk.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class DolbyVisionMp4RpuCountTest {
    private class TestMp4Extractor : Extractor {
        lateinit var output: TrackOutput
        override fun init(output: ExtractorOutput) { this.output = output.track(0, C.TRACK_TYPE_VIDEO) }
        override fun sniff(input: ExtractorInput) = true
        override fun read(input: ExtractorInput, seekPosition: PositionHolder) = C.RESULT_END_OF_INPUT
        override fun seek(position: Long, timeUs: Long) {}
        override fun release() {}
    }

    private var attempted = 0
    private var converted = 0
    private var rewrittenLen = 0

    @Before fun mockBridge() {
        mockkObject(DoviBridge)
        every { DoviBridge.isAvailable() } returns false
        every {
            DoviBridge.processVideoSampleNonAllocating(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } answers {
            val counts = arg<DoviBridge.SampleRpuCounts>(10)
            counts.attempted = attempted
            counts.converted = converted
            if (rewrittenLen > 0) {
                val out = arg<DoviBridge.SampleOutBuffer>(11)
                if (out.bytes.size < rewrittenLen) out.bytes = ByteArray(rewrittenLen)
            }
            rewrittenLen
        }
    }

    @After fun unmockBridge() = unmockkObject(DoviBridge)

    private fun setup(config: DolbyVisionConversionConfig, stripDvRpu: Boolean = false): Pair<TrackOutput, TrackOutput> {
        val source = TestMp4Extractor()
        val downstream = mockk<TrackOutput>(relaxed = true)
        val output = mockk<ExtractorOutput>(relaxed = true)
        every { output.track(0, C.TRACK_TYPE_VIDEO) } returns downstream
        DolbyVisionExtractorsFactory(ExtractorsFactory { arrayOf(source) }, config, stripDvRpu = stripDvRpu)
            .createExtractors().single().init(output)
        return source.output to downstream
    }

    private fun feed(track: TrackOutput, timeUs: Long) {
        track.sampleData(ParsableByteArray(SAMPLE.copyOf()), SAMPLE.size, TrackOutput.SAMPLE_DATA_PART_MAIN)
        track.sampleMetadata(timeUs, C.BUFFER_FLAG_KEY_FRAME, SAMPLE.size, 0, null)
    }

    private fun dvFormat(codecs: String) =
        Format.Builder().setSampleMimeType("video/dolby-vision").setCodecs(codecs).build()

    @Test fun convertedAndDroppedRpusReachTheSessionUnderTheModeThatRan() {
        val stats = DolbyVisionStatsSession()
        val (track, _) = setup(DolbyVisionConversionConfig(active = true, stats = stats))
        track.format(dvFormat("dvhe.07.06"))

        attempted = 3; converted = 2
        feed(track, 0)
        attempted = 1; converted = 1
        feed(track, 40_000)

        assertEquals(3L, stats.getRpusConverted(1))
        assertEquals(0L, stats.getRpusConverted(2))
        assertEquals(1L, stats.getRpuDropCount())
        assertEquals("1:3", stats.rpusConvertedByModeLabel())
    }

    @Test fun manualDv81CountsUnderMode2() {
        val stats = DolbyVisionStatsSession()
        val (track, _) = setup(DolbyVisionConversionConfig(active = true, manualDv81 = true, stats = stats))
        track.format(dvFormat("dvhe.07.06"))

        attempted = 2; converted = 2
        feed(track, 0)

        assertEquals(2L, stats.getRpusConverted(2))
        assertEquals(0L, stats.getRpuDropCount())
    }

    @Test fun stripOnlyRecordsNoConversions() {
        val stats = DolbyVisionStatsSession()
        val (track, _) = setup(DolbyVisionConversionConfig(active = false, stats = stats), stripDvRpu = true)
        track.format(dvFormat("dvhe.08.06"))

        attempted = 2; converted = 0
        feed(track, 0)

        assertNull(stats.rpusConvertedByModeLabel())
        assertEquals(0L, stats.getRpuDropCount())
    }

    @Test fun rewrittenSampleLengthGoesDownstream() {
        val stats = DolbyVisionStatsSession()
        val (track, downstream) = setup(DolbyVisionConversionConfig(active = true, stats = stats))
        track.format(dvFormat("dvhe.07.06"))

        attempted = 1; converted = 1; rewrittenLen = 9000
        feed(track, 0)

        verify(exactly = 1) { downstream.sampleMetadata(0, C.BUFFER_FLAG_KEY_FRAME, 9000, 0, null) }
    }

    private companion object {
        // One length-delimited slice NAL followed by one RPU NAL (type 62).
        val SAMPLE = byteArrayOf(
            0, 0, 0, 3, 0x26, 0x01, 0x11,
            0, 0, 0, 3, 0x7C, 0x01, 0x19
        )
    }
}
