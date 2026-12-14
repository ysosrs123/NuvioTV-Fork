package com.nuvio.tv.core.player.dvmkv

import androidx.media3.common.C
import androidx.media3.extractor.text.SubtitleParser
import com.nuvio.tv.core.player.avi.ArraySource
import com.nuvio.tv.core.player.avi.RecordingOutput
import com.nuvio.tv.core.player.avi.runExtractor
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class MatroskaBlockAdditionalSkipTest {

    private fun element(id: Int, vararg content: ByteArray): ByteArray {
        val body = content.fold(ByteArray(0)) { acc, part -> acc + part }
        val out = ByteArrayOutputStream()
        var shift = when {
            id > 0xFFFFFF -> 24
            id > 0xFFFF -> 16
            id > 0xFF -> 8
            else -> 0
        }
        while (shift >= 0) {
            out.write((id ushr shift) and 0xFF)
            shift -= 8
        }
        require(body.size < 0x3FFF)
        if (body.size < 0x7F) {
            out.write(0x80 or body.size)
        } else {
            out.write(0x40 or (body.size shr 8))
            out.write(body.size and 0xFF)
        }
        out.write(body)
        return out.toByteArray()
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun uint(id: Int, value: Int) = element(id, bytes(value))

    private fun float32(id: Int, value: Float): ByteArray {
        val bits = java.lang.Float.floatToIntBits(value)
        return element(id, ByteArray(4) { (bits ushr (8 * (3 - it))).toByte() })
    }

    private fun file(): ByteArray {
        val header = element(
            0x1A45DFA3,
            element(0x4282, "matroska".toByteArray()), uint(0x4287, 4), uint(0x4285, 2)
        )
        val info = element(0x1549A966, element(0x2AD7B1, bytes(0x0F, 0x42, 0x40)), float32(0x4489, 1000f))
        val track = element(
            0xAE,
            uint(0xD7, 1), uint(0x83, 2), element(0x86, "A_AC3".toByteArray()),
            element(0xE1, float32(0xB5, 48000f), uint(0x9F, 2))
        )
        // Inside the BlockAdditional of a block for an unknown track: bytes that read like a SimpleBlock
        // of track 1 (timecode 999, payload starting 0x77) if the reader does not skip them.
        val decoy = element(0xA3, bytes(0x81, 0x03, 0xE7, 0x80, 0x77, 0x77, 0x77, 0x77))
        val unknownTrackGroup = element(
            0xA0,
            element(0xA1, bytes(0x82, 0x00, 0x00, 0x00, 0x11, 0x22)),
            element(0x75A1, element(0xA6, uint(0xEE, 1), element(0xA5, decoy)))
        )
        val realBlock = element(0xA3, bytes(0x81, 0x00, 0x00, 0x80, 0x0B, 0x77, 0x01, 0x02))
        val cluster = element(0x1F43B675, uint(0xE7, 0), unknownTrackGroup, realBlock)
        val segment = element(0x18538067, info, element(0x1654AE6B, track), cluster)
        return header + segment
    }

    @Test
    fun `a BlockAdditional of a skipped block is skipped with it`() {
        val output = RecordingOutput()
        val extractor = MatroskaExtractor(SubtitleParser.Factory.UNSUPPORTED, 0, null)
        extractor.init(output)
        runExtractor(extractor, ArraySource(file()))

        val samples = output.track(C.TRACK_TYPE_AUDIO).samples
        assertEquals(1, samples.size)
        assertEquals(0x0B, samples[0].firstByte)
    }
}
