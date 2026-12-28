package com.nuvio.tv.core.synctest

import com.nuvio.tv.core.streamrules.AudioFormat
import com.nuvio.tv.ui.screens.player.AUDIO_DELAY_MAX_MS
import com.nuvio.tv.ui.screens.player.AUDIO_DELAY_MIN_MS
import com.nuvio.tv.ui.screens.player.AudioDelayFormatClass
import com.nuvio.tv.ui.screens.player.syncTestPictureShare
import com.nuvio.tv.ui.screens.player.syncTestStep
import com.nuvio.tv.ui.screens.settings.syncTestSeconds
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import java.util.zip.GZIPInputStream

class SyncTestTest {
    @After
    fun closed() = SyncTest.close()

    @Test
    fun `only kinds the output takes are offered, decoded sound always`() {
        assertEquals(listOf(SyncTestClip.DECODED), SyncTestClip.offered(emptySet()))
        assertEquals(listOf(SyncTestClip.DOLBY, SyncTestClip.DECODED), SyncTestClip.offered(setOf(AudioFormat.DDP)))
        assertEquals(
            listOf(SyncTestClip.DOLBY, SyncTestClip.DTS, SyncTestClip.DECODED),
            SyncTestClip.offered(setOf(AudioFormat.DD, AudioFormat.DTS))
        )
        assertEquals(
            listOf(SyncTestClip.DOLBY, SyncTestClip.TRUEHD, SyncTestClip.DECODED),
            SyncTestClip.offered(setOf(AudioFormat.DD, AudioFormat.TRUEHD, AudioFormat.DTS))
        )
    }

    @Test
    fun `an output that says nothing gets every kind`() {
        assertEquals(AudioDelayFormatClass.entries.toSet(), SyncTestClip.offered(null).map { it.kind }.toSet())
    }

    @Test
    fun `the list comes back on the kind that was tested`() {
        SyncTest.start(SyncTestClip.DTS)
        assertTrue(SyncTest.active)
        SyncTest.finished()
        assertFalse(SyncTest.active)
        assertEquals(SyncTestStep.Choosing(AudioDelayFormatClass.HD), SyncTest.step.value)
        SyncTest.close()
        SyncTest.finished()
        assertEquals(SyncTestStep.Closed, SyncTest.step.value)
    }

    @Test
    fun `a test page that goes another way leaves nothing behind`() {
        SyncTest.start(SyncTestClip.DOLBY)
        SyncTest.left()
        assertEquals(SyncTestStep.Closed, SyncTest.step.value)
        SyncTest.start(SyncTestClip.DOLBY)
        SyncTest.finished()
        SyncTest.left()
        assertEquals(SyncTestStep.Choosing(AudioDelayFormatClass.DOLBY_DIGITAL), SyncTest.step.value)
    }

    @Test
    fun `only the test clip opens the test page`() {
        val clip = "file:///data/user/0/com.nuvio.tv.test/cache/sync_test/dolby.mkv"
        assertNull(SyncTest.clipAt(clip))
        assertTrue(SyncTest.isClip(clip))
        assertFalse(SyncTest.isClip("file:///storage/emulated/0/Movies/film.mkv"))
        SyncTest.start(SyncTestClip.DOLBY)
        assertEquals(SyncTestClip.DOLBY, SyncTest.clipAt(clip))
        assertNull(SyncTest.clipAt("https://example.com/film.mkv"))
        assertNull(SyncTest.clipAt("file:///storage/emulated/0/Movies/film.mkv"))
        assertNull(SyncTest.clipAt("https://example.com/sync_test/dolby.mkv"))
    }

    @Test
    fun `a link closes the test, and leaving its page afterwards brings no list back`() {
        SyncTest.start(SyncTestClip.DOLBY)
        SyncTest.close()
        SyncTest.finished()
        SyncTest.left()
        assertEquals(SyncTestStep.Closed, SyncTest.step.value)
    }

    @Test
    fun `steps are 25 ms and stop at the ends`() {
        assertEquals(25, syncTestStep(0, later = true))
        assertEquals(-25, syncTestStep(0, later = false))
        assertEquals(AUDIO_DELAY_MAX_MS, syncTestStep(AUDIO_DELAY_MAX_MS, later = true))
        assertEquals(AUDIO_DELAY_MIN_MS, syncTestStep(AUDIO_DELAY_MIN_MS, later = false))
    }

    @Test
    fun `the picture shrinks only when the panel would cover the dial`() {
        assertEquals(1f, syncTestPictureShare(540f, 180f, 36f), 0.0001f)
        val share = syncTestPictureShare(540f, 260f, 36f)
        assertTrue(share < 1f)
        assertTrue(540f * 0.571f * share <= 540f - 260f - 36f + 0.01f)
    }

    @Test
    fun `seconds are written without a sign and with the language's comma`() {
        assertEquals("0.125", syncTestSeconds(-125, Locale.ENGLISH))
        assertEquals("0,125", syncTestSeconds(125, Locale.GERMAN))
    }

    @Test
    fun `every clip is in the app and unpacks to a Matroska file`() {
        val folder = listOf(File("src/main/assets/sync_test"), File("app/src/main/assets/sync_test")).first { it.isDirectory }
        SyncTestClip.entries.forEach { clip ->
            val head = GZIPInputStream(File(folder, "${clip.file}.bin").inputStream()).use { it.readNBytes(4) }
            assertEquals(clip.name, listOf(0x1A, 0x45, 0xDF, 0xA3), head.map { it.toInt() and 0xFF })
        }
    }
}
