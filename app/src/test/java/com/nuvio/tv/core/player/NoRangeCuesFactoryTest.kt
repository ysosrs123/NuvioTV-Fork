package com.nuvio.tv.core.player

import android.net.Uri
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.mkv.MatroskaExtractor
import com.nuvio.tv.core.player.dvmkv.MatroskaExtractor as DvMatroskaExtractor
import io.mockk.every
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoRangeCuesFactoryTest {
    private val link = "https://host.example/film.mkv"

    @After
    fun tearDown() = RangeIgnoringLinks.clear()

    private fun readerFor(headers: Map<String, List<String>>): DvMatroskaExtractor {
        val uri = mockk<Uri>(relaxed = true)
        every { uri.toString() } returns link
        val factory = DolbyVisionExtractorsFactory(
            ExtractorsFactory { arrayOf(MatroskaExtractor()) },
            DolbyVisionConversionConfig(active = false)
        )
        return factory.createExtractors(uri, headers).single() as DvMatroskaExtractor
    }

    @Test
    fun `a reader on a marked link leaves the index out and says so`() {
        RangeIgnoringLinks.note(link)
        val check = assertNotNullAndGet(readerFor(mapOf("Content-Length" to listOf("18706030371"))))
        assertTrue(check.asBoolean)
        assertFalse(RangeIgnoringLinks.indexJumpTried(link))
    }

    @Test
    fun `a reader on an unmarked link goes for the index`() {
        val check = assertNotNullAndGet(readerFor(mapOf("Accept-Ranges" to listOf("bytes"))))
        assertFalse(check.asBoolean)
        assertFalse(RangeIgnoringLinks.contains(link))
    }

    @Test
    fun `accept-ranges none on a whole-file first answer marks the link`() {
        val check = assertNotNullAndGet(readerFor(mapOf("Accept-Ranges" to listOf("none"))))
        assertTrue(check.asBoolean)
    }

    @Test
    fun `accept-ranges none on a partial first answer is not believed`() {
        val check = assertNotNullAndGet(
            readerFor(mapOf("Accept-Ranges" to listOf("none"), "Content-Range" to listOf("bytes 0-99/1000")))
        )
        assertFalse(check.asBoolean)
    }

    @Test
    fun `a link marked after the reader was made still counts when the index is first needed`() {
        val check = assertNotNullAndGet(readerFor(emptyMap()))
        RangeIgnoringLinks.onAnswer(link, link, "bytes=-4194304", 200, 18_706_030_371L, null)
        assertTrue(check.asBoolean)
    }

    private fun assertNotNullAndGet(reader: DvMatroskaExtractor) = reader.cuesOutOfReach.also { assertNotNull(it) }!!
}
