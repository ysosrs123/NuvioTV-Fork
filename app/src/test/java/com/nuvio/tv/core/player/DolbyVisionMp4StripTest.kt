package com.nuvio.tv.core.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mp4.Mp4Extractor
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Test

@UnstableApi
class DolbyVisionMp4StripTest {

    @Test
    fun stripKeepsProfile5DolbyVisionAndPassesSamplesThrough() {
        val (track, delegate) = wrappedVideoTrack(DolbyVisionConversionConfig(active = false), stripDvRpu = true)
        val formatSlot = slot<Format>()
        every { delegate.format(capture(formatSlot)) } returns Unit

        track.format(dvFormat("dvhe.05.06"))

        assertEquals(MimeTypes.VIDEO_DOLBY_VISION, formatSlot.captured.sampleMimeType)
        assertEquals("dvhe.05.06", formatSlot.captured.codecs)

        val data = ParsableByteArray(SAMPLE.copyOf())
        track.sampleData(data, SAMPLE.size, TrackOutput.SAMPLE_DATA_PART_MAIN)
        verify(exactly = 1) { delegate.sampleData(data, SAMPLE.size, TrackOutput.SAMPLE_DATA_PART_MAIN) }

        track.sampleMetadata(0L, C.BUFFER_FLAG_KEY_FRAME, SAMPLE.size, 0, null)
        verify(exactly = 1) { delegate.sampleMetadata(0L, C.BUFFER_FLAG_KEY_FRAME, SAMPLE.size, 0, null) }
    }

    @Test
    fun stripStillTurnsProfile8IntoHevc() {
        val (track, delegate) = wrappedVideoTrack(DolbyVisionConversionConfig(active = false), stripDvRpu = true)
        val formatSlot = slot<Format>()
        every { delegate.format(capture(formatSlot)) } returns Unit

        track.format(dvFormat("dvhe.08.06"))

        assertEquals(MimeTypes.VIDEO_H265, formatSlot.captured.sampleMimeType)
        assertEquals("hvc1.2.4.L153.B0", formatSlot.captured.codecs)
        assertEquals(C.COLOR_TRANSFER_ST2084, formatSlot.captured.colorInfo?.colorTransfer)

        // The sample is held for the rewrite instead of going straight to the delegate.
        val data = ParsableByteArray(SAMPLE.copyOf())
        track.sampleData(data, SAMPLE.size, TrackOutput.SAMPLE_DATA_PART_MAIN)
        verify(exactly = 0) { delegate.sampleData(any<ParsableByteArray>(), any(), any()) }
    }

    @Test
    fun stripStillTurnsProfile7IntoHevc() {
        val (track, delegate) = wrappedVideoTrack(DolbyVisionConversionConfig(active = false), stripDvRpu = true)
        val formatSlot = slot<Format>()
        every { delegate.format(capture(formatSlot)) } returns Unit

        track.format(dvFormat("dvhe.07.06"))

        assertEquals(MimeTypes.VIDEO_H265, formatSlot.captured.sampleMimeType)
        assertEquals("hvc1.2.4.L153.B0", formatSlot.captured.codecs)
    }

    @Test
    fun profile7ConversionWithoutStripStillSignalsProfile8() {
        val (track, delegate) = wrappedVideoTrack(
            DolbyVisionConversionConfig(active = true, stats = DolbyVisionStatsSession()),
            stripDvRpu = false
        )
        val formatSlot = slot<Format>()
        every { delegate.format(capture(formatSlot)) } returns Unit

        track.format(dvFormat("dvhe.07.06"))

        assertEquals(MimeTypes.VIDEO_DOLBY_VISION, formatSlot.captured.sampleMimeType)
        assertEquals("dvhe.08.06", formatSlot.captured.codecs)
    }

    private fun wrappedVideoTrack(
        config: DolbyVisionConversionConfig,
        stripDvRpu: Boolean
    ): Pair<TrackOutput, TrackOutput> {
        val mockExtractor = mockk<Mp4Extractor>(relaxed = true)
        val factory = DolbyVisionExtractorsFactory(
            delegate = ExtractorsFactory { arrayOf(mockExtractor) },
            config = config,
            stripDvRpu = stripDvRpu
        )
        val wrappedExtractor = factory.createExtractors().single()

        val mockExtractorOutput = mockk<ExtractorOutput>(relaxed = true)
        val mockTrackOutput = mockk<TrackOutput>(relaxed = true)
        every { mockExtractorOutput.track(any(), C.TRACK_TYPE_VIDEO) } returns mockTrackOutput
        val extractorOutputSlot = slot<ExtractorOutput>()
        every { mockExtractor.init(capture(extractorOutputSlot)) } returns Unit

        wrappedExtractor.init(mockExtractorOutput)
        return extractorOutputSlot.captured.track(1, C.TRACK_TYPE_VIDEO) to mockTrackOutput
    }

    private fun dvFormat(codecs: String): Format = Format.Builder()
        .setId("1")
        .setSampleMimeType(MimeTypes.VIDEO_DOLBY_VISION)
        .setCodecs(codecs)
        .build()

    private companion object {
        // One length-delimited slice NAL followed by one RPU NAL (type 62).
        val SAMPLE = byteArrayOf(
            0, 0, 0, 3, 0x26, 0x01, 0x11,
            0, 0, 0, 3, 0x7C, 0x01, 0x19
        )
    }
}
