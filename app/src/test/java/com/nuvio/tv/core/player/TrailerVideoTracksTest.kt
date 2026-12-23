package com.nuvio.tv.core.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.RendererCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailerVideoTracksTest {
    private val handled = RendererCapabilities.create(C.FORMAT_HANDLED)
    private val unsupported = RendererCapabilities.create(C.FORMAT_UNSUPPORTED_SUBTYPE)

    private fun video(mime: String, codecs: String): Format =
        Format.Builder().setSampleMimeType(mime).setCodecs(codecs).build()

    private val avc = video(MimeTypes.VIDEO_H264, "avc1.640028")
    private val hevc = video(MimeTypes.VIDEO_H265, "hvc1.1.6.L150.90")
    private val hdr10 = video(MimeTypes.VIDEO_H265, "hvc1.2.4.L150.90")
    private val dolbyVision = video(MimeTypes.VIDEO_DOLBY_VISION, "dvh1.05.06")

    private fun usable(formats: List<Format>, support: IntArray): List<Boolean> {
        val table = arrayOf(support)
        preferOrdinaryColour(listOf(formats), table)
        return table[0].map { RendererCapabilities.getFormatSupport(it) == C.FORMAT_HANDLED }
    }

    @Test
    fun `Dolby Vision and HDR10 are told apart from ordinary colour`() {
        assertTrue(isHdrTrailerTrack(dolbyVision))
        assertTrue(isHdrTrailerTrack(hdr10))
        assertFalse(isHdrTrailerTrack(avc))
        assertFalse(isHdrTrailerTrack(hevc))
    }

    @Test
    fun `ordinary versions win over Dolby Vision and HDR10`() {
        assertEquals(
            listOf(true, false, true, false),
            usable(listOf(avc, dolbyVision, hevc, hdr10), IntArray(4) { handled })
        )
    }

    @Test
    fun `a trailer that only comes in Dolby Vision still plays`() {
        assertEquals(listOf(true), usable(listOf(dolbyVision), intArrayOf(handled)))
    }

    @Test
    fun `an ordinary version the box can't play does not count`() {
        assertEquals(listOf(false, true), usable(listOf(hevc, hdr10), intArrayOf(unsupported, handled)))
    }

    @Test
    fun `the report line names the source and format without an address`() {
        val line = TrailerFormatNote.describe("trailers.example.net", dolbyVision, listOf(dolbyVision, avc))

        assertEquals("another link, video/dolby-vision dvh1.05.06, 1 of 2 versions HDR", line)
        assertEquals("YouTube", TrailerFormatNote.source("rr1---sn-abc.googlevideo.com"))
        assertEquals("IMDb", TrailerFormatNote.source("imdb-video.media-imdb.com"))
    }
}
