package com.nuvio.tv.core.player.avi

import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Log
import androidx.media3.common.util.ParsableByteArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class ListChunkTest {

    @Before
    fun silenceLog() = Log.setLogLevel(Log.LOG_LEVEL_OFF)

    @After
    fun restoreLog() = Log.setLogLevel(Log.LOG_LEVEL_ALL)

    private fun le(value: Int): ByteArray =
        byteArrayOf(value.toByte(), (value shr 8).toByte(), (value shr 16).toByte(), (value shr 24).toByte())

    private fun chunk(id: String, body: ByteArray, padded: Boolean = true): ByteArray =
        id.toByteArray(Charsets.ISO_8859_1) + le(body.size) + body + ByteArray(if (padded) body.size and 1 else 0)

    private fun list(type: String, vararg chunks: ByteArray, padded: Boolean = true): ByteArray =
        chunk("LIST", chunks.fold(type.toByteArray(Charsets.ISO_8859_1)) { all, next -> all + next }, padded)

    private fun streamHeader(type: String): ByteArray =
        chunk("strh", type.toByteArray(Charsets.ISO_8859_1) + ByteArray(52))

    private val videoFormat = chunk("strf", ByteArray(16) + "XVID".toByteArray(Charsets.ISO_8859_1) + ByteArray(20))
    private val mp3Format = chunk(
        "strf",
        byteArrayOf(0x55, 0, 2, 0) + le(48_000) + le(16_000) + byteArrayOf(1, 0, 0, 0, 0, 0)
    )

    private fun parse(body: ByteArray) = ListChunk.parseFrom(AviExtractor.FOURCC_hdrl, ParsableByteArray(body))

    @Test
    fun oddSizedChunkIsFollowedByItsPaddingByte() {
        val name = "Video 1".toByteArray(Charsets.ISO_8859_1)
        assertEquals(1, name.size and 1)
        val header = parse(
            list("strl", streamHeader("vids"), videoFormat, chunk("strn", name), chunk("JUNK", ByteArray(16))) +
                list("strl", streamHeader("auds"), mp3Format)
        )

        assertEquals(2, header.children.size)
        val video = header.children[0] as ListChunk
        assertEquals("Video 1", video.getChild(StreamNameChunk::class.java)?.name)
        assertEquals(MimeTypes.VIDEO_MP4V, video.getChild(StreamFormatChunk::class.java)?.format?.sampleMimeType)
        val audio = header.children[1] as ListChunk
        assertNotNull(audio.getChild(AviStreamHeaderChunk::class.java))
        assertEquals(MimeTypes.AUDIO_MPEG, audio.getChild(StreamFormatChunk::class.java)?.format?.sampleMimeType)
    }

    @Test
    fun headerWrittenByFfmpegWithAnOddSizedStreamNameIsRead() {
        val body = javaClass.classLoader!!.getResourceAsStream("avi/ffmpeg-odd-strn-hdrl.bin")!!.use { it.readBytes() }
        val header = parse(body)

        assertNotNull(header.getChild(AviMainHeaderChunk::class.java))
        val streams = header.children.filterIsInstance<ListChunk>().filter { it.type == AviExtractor.FOURCC_strl }
        assertEquals(2, streams.size)
        assertEquals(MimeTypes.VIDEO_MP4V, streams[0].getChild(StreamFormatChunk::class.java)?.format?.sampleMimeType)
        assertEquals(MimeTypes.AUDIO_MPEG, streams[1].getChild(StreamFormatChunk::class.java)?.format?.sampleMimeType)
        val names = streams.map { it.getChild(StreamNameChunk::class.java)?.name?.trimEnd(Char(0)) }
        assertEquals(listOf("Castellano", "Castellano"), names)
    }

    @Test
    fun oddSizedChunkWithoutPaddingKeepsTheStreamsAfterIt() {
        val name = "Video 1".toByteArray(Charsets.ISO_8859_1)
        val header = parse(
            list(
                "strl", streamHeader("vids"), videoFormat, chunk("strn", name, padded = false), chunk("JUNK", ByteArray(16)),
                padded = false
            ) + list("strl", streamHeader("auds"), mp3Format)
        )

        assertEquals(2, header.children.size)
        assertEquals("Video 1", (header.children[0] as ListChunk).getChild(StreamNameChunk::class.java)?.name)
        val audio = header.children[1] as ListChunk
        assertEquals(MimeTypes.AUDIO_MPEG, audio.getChild(StreamFormatChunk::class.java)?.format?.sampleMimeType)
    }

    @Test
    fun shortFixedSizeChunksAreLeftOutWithoutThrowing() {
        val header = parse(
            chunk("avih", ByteArray(24)) +
                list("strl", chunk("strh", "vids".toByteArray(Charsets.ISO_8859_1) + ByteArray(20)), videoFormat) +
                list("strl", streamHeader("vids"), chunk("strf", ByteArray(12))) +
                list("strl", streamHeader("auds"), chunk("strf", byteArrayOf(0x55, 0, 2, 0, 0, 0, 0, 0)))
        )

        assertEquals(3, header.children.size)
        header.children.forEach { assertNull((it as ListChunk).getChild(StreamFormatChunk::class.java)) }
        assertNull((header.children[0] as ListChunk).getChild(AviStreamHeaderChunk::class.java))
    }

    @Test
    fun chunkRunningPastItsListEndsTheListWithoutThrowing() {
        val tooLong = "JUNK".toByteArray(Charsets.ISO_8859_1) + le(5_000) + ByteArray(12)
        val header = parse(list("strl", streamHeader("vids"), videoFormat) + tooLong)

        assertEquals(1, header.children.size)
        assertNotNull((header.children[0] as ListChunk).getChild(StreamFormatChunk::class.java))
    }

    @Test
    fun negativeChunkSizeEndsTheList() {
        val broken = "strn".toByteArray(Charsets.ISO_8859_1) + le(-2) + ByteArray(12)
        assertEquals(1, parse(list("strl", streamHeader("vids"), videoFormat) + broken).children.size)
    }

    @Test
    fun listRunningPastItsParentIsReadToTheEnd() {
        val inner = "strl".toByteArray(Charsets.ISO_8859_1) + streamHeader("auds") + mp3Format
        val header = parse("LIST".toByteArray(Charsets.ISO_8859_1) + le(inner.size + 64) + inner)

        val audio = header.children.single() as ListChunk
        assertEquals(MimeTypes.AUDIO_MPEG, audio.getChild(StreamFormatChunk::class.java)?.format?.sampleMimeType)
    }
}
