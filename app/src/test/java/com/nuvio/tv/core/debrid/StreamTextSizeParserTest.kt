package com.nuvio.tv.core.debrid

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.domain.model.StreamDebridCacheState
import com.nuvio.tv.domain.model.StreamDebridCacheStatus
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
    fun `an episode in a cached season pack has its own size, not the pack's`() {
        val pack = 108_662_672_589L
        val episode = sampleStream(
            name = "Torrentio 4K",
            title = "Show Seasons 1 to 5 (S01-S05)\nSeason 02/Show - S02E11.mp4\n👤 14 💾 1.48 GB ⚙️ Example",
            description = null
        ).cached(pack)
        assertEquals((1.48 * 1024 * 1024 * 1024).toLong(), StreamTextSizeParser.effectiveSizeBytes(episode))
        val formatted = episode.copy(description = "Show S02E11\n💾 1.48 GB\n📦 101.2 GB")
        assertEquals((1.48 * 1024 * 1024 * 1024).toLong(), StreamTextSizeParser.effectiveSizeBytes(formatted))
    }

    @Test
    fun `a cached single file keeps the service's exact size`() {
        val exact = 58_200_000_000L
        listOf("💾 54.2 GB", "💾 58.2 GB", "no size here").forEach { text ->
            assertEquals(exact, StreamTextSizeParser.effectiveSizeBytes(sampleStream("Movie", text, null).cached(exact)))
        }
        val unknown = sampleStream("Movie", "💾 2 GB", null)
        assertEquals(2048L * 1024 * 1024, StreamTextSizeParser.effectiveSizeBytes(unknown.cached(null)))
        assertEquals(2048L * 1024 * 1024, StreamTextSizeParser.effectiveSizeBytes(unknown.cached(0L)))
    }

    @Test
    fun `a speed in the text is not the file's size`() {
        listOf("25 MB/s", "25.3 Mb/s", "25MiB / sec", "3 GB/s").forEach { assertNull(StreamTextSizeParser.sizeBytesFromText(it)) }
        val exact = 58_200_000_000L
        val speedOnly = sampleStream("Movie", "⚡ 25 MB/s", null)
        assertEquals(exact, StreamTextSizeParser.effectiveSizeBytes(speedOnly.cached(exact)))
        assertFalse(StreamTextSizeParser.writesDecimalSize(speedOnly, 25_000_000L))
        val both = sampleStream("Movie", "25.3 Mb/s | 58.2 GB", null)
        assertEquals((58.2 * 1024 * 1024 * 1024).toLong(), StreamTextSizeParser.sizeBytesFromStreamText(both))
        assertEquals(exact, StreamTextSizeParser.effectiveSizeBytes(both.cached(exact)))
        assertTrue(StreamTextSizeParser.writesDecimalSize(both, exact))
        assertEquals((1.48 * 1024 * 1024 * 1024).toLong(), StreamTextSizeParser.sizeBytesFromText("1.48 GB / S02E11"))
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

    private fun Stream.cached(size: Long?) = copy(
        debridCacheStatus = StreamDebridCacheStatus(
            providerId = "torbox",
            providerName = "Torbox",
            state = StreamDebridCacheState.CACHED,
            cachedSize = size
        )
    )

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
