package com.nuvio.tv.core.player

import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.common.FileTypes
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.avi.AviExtractor
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.extractor.ts.Ac3Extractor
import androidx.media3.extractor.mp3.Mp3Extractor
import com.nuvio.tv.core.player.avi.ArraySource
import com.nuvio.tv.core.player.avi.RecordingOutput
import com.nuvio.tv.core.player.avi.SourceInput
import com.nuvio.tv.core.player.avi.runExtractor
import java.io.ByteArrayOutputStream
import java.io.EOFException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** An AVI with MP3 sound, opened from a link that names no file type, as torrent links do. */
class AviBeforeMp3Test {

    private val file = aviWithMp3Sound()

    /** Media3's own order, read without building every reader (some need Android). */
    @Test
    fun stockOrderAsksTheMp3ReaderBeforeTheAviReader() {
        val order = DefaultExtractorsFactory::class.java.declaredFields
            .filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == IntArray::class.java }
            .map { field -> field.isAccessible = true; field.get(null) as IntArray }
            .single { it.contains(FileTypes.MP3) && it.contains(FileTypes.AVI) }
        assertTrue("Media3 no longer asks the MP3 reader before the AVI reader", order.indexOf(FileTypes.MP3) < order.indexOf(FileTypes.AVI))
    }

    @Test
    fun inThatOrderTheMp3ReaderTakesTheFile() {
        assertTrue(firstThatSniffs(stock.createExtractors()) is Mp3Extractor)
    }

    @Test
    fun aviReaderTakesTheFileAndFindsThePicture() {
        val extractor = firstThatSniffs(AviTrackFormatExtractorsFactory(stock).createExtractors())
        assertTrue(extractor.underlyingImplementation is com.nuvio.tv.core.player.avi.AviExtractor)

        val output = RecordingOutput()
        extractor.init(output)
        runExtractor(extractor, ArraySource(file))
        assertEquals(MimeTypes.VIDEO_MP4V, output.track(C.TRACK_TYPE_VIDEO).format?.sampleMimeType)
        assertEquals(MimeTypes.AUDIO_MPEG, output.track(C.TRACK_TYPE_AUDIO).format?.sampleMimeType)
    }

    @Test
    fun otherReadersKeepTheirOrder() {
        val arc = AviTrackFormatExtractorsFactory(stock).createExtractors()
        assertTrue(arc.first().underlyingImplementation is com.nuvio.tv.core.player.avi.AviExtractor)
        assertEquals(listOf(Ac3Extractor::class.java, Mp3Extractor::class.java), arc.drop(1).map { it.javaClass })
    }

    /** The player opens links through this overload: a link that names no file type gets the plain order. */
    @Test
    fun theLinkOverloadAlsoAsksTheAviReaderFirst() {
        val link = io.mockk.mockk<android.net.Uri>(relaxed = true)
        val extractor = firstThatSniffs(AviTrackFormatExtractorsFactory(stock).createExtractors(link, emptyMap()))
        assertTrue(extractor.underlyingImplementation is com.nuvio.tv.core.player.avi.AviExtractor)
    }

    /** The stretch of Media3's default order that matters here: AC-3 and MP3 before AVI. */
    private val stock = object : ExtractorsFactory {
        override fun createExtractors(): Array<Extractor> = arrayOf(
            Ac3Extractor(),
            Mp3Extractor(),
            AviExtractor(AviExtractor.FLAG_EMIT_RAW_SUBTITLE_DATA, SubtitleParser.Factory.UNSUPPORTED),
        )

        override fun createExtractors(uri: android.net.Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
            createExtractors()
    }

    private fun firstThatSniffs(extractors: Array<Extractor>): Extractor =
        extractors.first { extractor ->
            try {
                extractor.sniff(SourceInput(ArraySource(file)))
            } catch (_: EOFException) {
                false
            }
        }

    private fun aviWithMp3Sound(): ByteArray {
        val frames = 10
        val hdrl = Bytes().apply {
            chunk("avih") { u32(40_000); u32(0); u32(0); u32(0); u32(frames.toLong()); u32(0); u32(2); u32(0); u32(320); u32(240); repeat(4) { u32(0) } }
            list("strl") {
                chunk("strh") { tag("vids"); tag("XVID"); u32(0); u32(0); u32(0); u32(1); u32(25); u32(0); u32(frames.toLong()); u32(0); u32(0); u32(0); u32(0); u32(0) }
                chunk("strf") { u32(40); u32(320); u32(240); u16(1); u16(24); tag("XVID"); u32(320L * 240 * 3); repeat(4) { u32(0) } }
            }
            list("strl") {
                chunk("strh") { tag("auds"); u32(0); u32(0); u32(0); u32(0); u32(1); u32(16_000); u32(0); u32(MP3_FRAME * MP3_FRAMES_PER_CHUNK.toLong() * frames); u32(0); u32(0); u32(1); u32(0); u32(0) }
                chunk("strf") { u16(0x55); u16(2); u32(48_000); u32(16_000); u16(1); u16(0); u16(0) }
            }
        }
        val movi = Bytes().apply {
            repeat(frames) { frame ->
                chunk("01wb") { repeat(MP3_FRAMES_PER_CHUNK) { write(mp3Frame()) } }
                chunk("00dc") { write(ByteArray(VIDEO_CHUNK).also { it[0] = frame.toByte() }) }
            }
        }
        val body = Bytes().apply {
            tag("AVI ")
            list("hdrl") { write(hdrl.toByteArray()) }
            list("movi") { write(movi.toByteArray()) }
        }
        return Bytes().apply { tag("RIFF"); u32(body.size().toLong()); write(body.toByteArray()) }.toByteArray()
    }

    /** MPEG-1 Layer III, 128 kbit/s, 48 kHz, stereo: 144 * 128000 / 48000 = 384 bytes. */
    private fun mp3Frame(): ByteArray = ByteArray(MP3_FRAME).also {
        it[0] = 0xFF.toByte(); it[1] = 0xFB.toByte(); it[2] = 0x94.toByte(); it[3] = 0x00
    }

    private class Bytes : ByteArrayOutputStream() {
        fun tag(s: String) = write(s.toByteArray(Charsets.ISO_8859_1))
        fun u16(v: Int) { write(v and 0xFF); write((v shr 8) and 0xFF) }
        fun u32(v: Long) { for (i in 0 until 4) write(((v shr (8 * i)) and 0xFF).toInt()) }
        fun chunk(id: String, body: Bytes.() -> Unit) {
            val inner = Bytes().apply(body)
            tag(id); u32(inner.size().toLong()); write(inner.toByteArray())
            if (inner.size() % 2 == 1) write(0)
        }
        fun list(type: String, body: Bytes.() -> Unit) {
            val inner = Bytes().apply(body)
            tag("LIST"); u32(inner.size() + 4L); tag(type); write(inner.toByteArray())
        }
    }

    private companion object {
        const val MP3_FRAME = 384
        const val MP3_FRAMES_PER_CHUNK = 6
        const val VIDEO_CHUNK = 600
    }
}
