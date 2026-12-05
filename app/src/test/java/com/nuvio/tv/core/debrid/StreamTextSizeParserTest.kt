package com.nuvio.tv.core.debrid

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamTextSizeParserTest {

    @Test
    fun `parses emoji style size line`() {
        val streamTitle = "Movie.Name.2024.1080p.WEB-DL\n👤 12 💾 1.81 GB ⚙️ ExampleIndexer"
        assertEquals(
            (1.81 * 1024 * 1024 * 1024).toLong(),
            StreamTextSizeParser.sizeBytesFromText(streamTitle)
        )
    }

    @Test
    fun `parses plain sizes across units`() {
        assertEquals(700L * 1024 * 1024, StreamTextSizeParser.sizeBytesFromText("700 MB"))
        assertEquals(
            (1.5 * 1024 * 1024 * 1024 * 1024).toLong(),
            StreamTextSizeParser.sizeBytesFromText("1.5 TB")
        )
        assertEquals(512L * 1024, StreamTextSizeParser.sizeBytesFromText("512KB"))
    }

    @Test
    fun `parses binary unit spellings like AIOStreams writes them`() {
        assertEquals(
            (1.44 * 1024 * 1024 * 1024).toLong(),
            StreamTextSizeParser.sizeBytesFromText("📦 1.44 GiB 📊 3.81 Mbps")
        )
        assertEquals(
            (5.71 * 1024 * 1024 * 1024).toLong(),
            StreamTextSizeParser.sizeBytesFromText("5.71GiB")
        )
        assertEquals(700L * 1024 * 1024, StreamTextSizeParser.sizeBytesFromText("700 MiB"))
        assertEquals(
            (1.2 * 1024 * 1024 * 1024 * 1024).toLong(),
            StreamTextSizeParser.sizeBytesFromText("1.2 tib")
        )
        assertEquals(512L * 1024, StreamTextSizeParser.sizeBytesFromText("512 KiB"))
    }

    @Test
    fun `GB and GiB give the same size`() {
        assertEquals(
            StreamTextSizeParser.sizeBytesFromText("5.9 GB"),
            StreamTextSizeParser.sizeBytesFromText("5.9 GiB")
        )
    }

    @Test
    fun `bitrates are not read as sizes`() {
        assertNull(StreamTextSizeParser.sizeBytesFromText("15.2 Mbps"))
        assertNull(StreamTextSizeParser.sizeBytesFromText("15.2 MiBps"))
        assertNull(StreamTextSizeParser.sizeBytesFromText("640 kbit"))
    }

    @Test
    fun `parses comma decimal separator`() {
        assertEquals(
            (2.4 * 1024 * 1024 * 1024).toLong(),
            StreamTextSizeParser.sizeBytesFromText("💾 2,4 GB")
        )
    }

    @Test
    fun `does not misread resolution year or bitrate tokens`() {
        assertNull(StreamTextSizeParser.sizeBytesFromText("Movie.2024.2160p.x265.10bit"))
        assertNull(StreamTextSizeParser.sizeBytesFromText("audio 320kbps AAC"))
        assertNull(StreamTextSizeParser.sizeBytesFromText(null))
        assertNull(StreamTextSizeParser.sizeBytesFromText("  "))
    }

    @Test
    fun `stream text lookup prefers description then title then name`() {
        val stream = sampleStream(
            name = "Tortoise 4k",
            title = "Movie\n💾 2 GB",
            description = "💾 1 GB"
        )
        assertEquals(1024L * 1024 * 1024, StreamTextSizeParser.sizeBytesFromStreamText(stream))

        val titleOnly = sampleStream(name = "Tortoise 4k", title = "Movie\n💾 2 GB", description = null)
        assertEquals(2048L * 1024 * 1024, StreamTextSizeParser.sizeBytesFromStreamText(titleOnly))
    }

    @Test
    fun `effective size prefers structured fields over text parsing`() {
        val structured = sampleStream(
            name = null,
            title = "Movie\n💾 2 GB",
            description = null
        ).copy(
            behaviorHints = StreamBehaviorHints(
                notWebReady = null,
                bingeGroup = null,
                countryWhitelist = null,
                proxyHeaders = null,
                videoSize = 123L
            )
        )
        assertEquals(123L, StreamTextSizeParser.effectiveSizeBytes(structured))

        val textOnly = sampleStream(name = null, title = "Movie\n💾 2 GB", description = null)
        assertEquals(2048L * 1024 * 1024, StreamTextSizeParser.effectiveSizeBytes(textOnly))
    }

    @Test
    fun `a size written in units of 1000 is recognised`() {
        val comet = sampleStream(name = "[RD+] Comet 4K", title = null, description = "💾 58.2 GB 🔎 Example")
        assertTrue(StreamTextSizeParser.writesDecimalSize(comet, 58_200_000_000L))
        assertTrue(StreamTextSizeParser.writesDecimalSize(comet, 58_249_000_000L))
    }

    @Test
    fun `a size written in units of 1024 keeps the badge as it is`() {
        val torrentio = sampleStream(name = "Torrentio 4K", title = "Movie\n👤 12 💾 54.2 GB ⚙️ Example", description = null)
        assertFalse(StreamTextSizeParser.writesDecimalSize(torrentio, 58_200_000_000L))
        val gib = sampleStream(name = null, title = null, description = "📦 58.2 GiB")
        assertFalse(StreamTextSizeParser.writesDecimalSize(gib, 58_200_000_000L))
    }

    @Test
    fun `small and whole sizes are told apart too`() {
        val small = sampleStream(name = null, title = null, description = "💾 1.2 GB")
        assertTrue(StreamTextSizeParser.writesDecimalSize(small, 1_200_000_000L))
        assertFalse(StreamTextSizeParser.writesDecimalSize(small, (1.2 * 1024 * 1024 * 1024).toLong()))
        val whole = sampleStream(name = null, title = null, description = "💾 4 GB")
        assertTrue(StreamTextSizeParser.writesDecimalSize(whole, 4_000_000_000L))
        assertFalse(StreamTextSizeParser.writesDecimalSize(whole, 4L * 1024 * 1024 * 1024))
        val megabytes = sampleStream(name = null, title = null, description = "💾 975 MB")
        assertTrue(StreamTextSizeParser.writesDecimalSize(megabytes, 975_000_000L))
        assertFalse(StreamTextSizeParser.writesDecimalSize(megabytes, 975L * 1024 * 1024))
    }

    @Test
    fun `a size that fits neither way keeps the badge as it is`() {
        val pack = sampleStream(name = null, title = null, description = "📦 120 GB pack")
        assertFalse(StreamTextSizeParser.writesDecimalSize(pack, 58_200_000_000L))
        val none = sampleStream(name = "Example", title = null, description = "4K DV REMUX")
        assertFalse(StreamTextSizeParser.writesDecimalSize(none, 58_200_000_000L))
        assertFalse(StreamTextSizeParser.writesDecimalSize(sampleStream(null, null, "58.2 GB"), 0L))
    }

    @Test
    fun `megabytes are compared the same way`() {
        assertTrue(StreamTextSizeParser.writesDecimalSize(sampleStream(null, null, "850 MB"), 850_000_000L))
        assertFalse(StreamTextSizeParser.writesDecimalSize(sampleStream(null, null, "811 MB"), 850_000_000L))
    }

    private fun sampleStream(name: String?, title: String?, description: String?): Stream = Stream(
        name = name,
        title = title,
        description = description,
        url = null,
        ytId = null,
        infoHash = "abc",
        fileIdx = null,
        externalUrl = null,
        behaviorHints = null,
        addonName = "Tortoise",
        addonLogo = null
    )
}
