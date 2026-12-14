package com.nuvio.tv.core.player

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvSubtitleSweepTest {

    @Test
    fun `only MPV files older than a day go`() {
        val dir = Files.createTempDirectory("subs").toFile()
        val now = 10L * MPV_SUBTITLE_MAX_AGE_MS
        val oldMpv = File(dir, "mpv_123.srt").apply { writeText("x"); setLastModified(now - MPV_SUBTITLE_MAX_AGE_MS - 1_000) }
        val oldSync = File(dir, "mpv_autosync_ab_cd.srt").apply { writeText("x"); setLastModified(now - 3 * MPV_SUBTITLE_MAX_AGE_MS) }
        val freshMpv = File(dir, "mpv_456.vtt").apply { writeText("x"); setLastModified(now - 60_000) }
        val external = File(dir, "0_en_Name.srt").apply { writeText("x"); setLastModified(now - 3 * MPV_SUBTITLE_MAX_AGE_MS) }

        assertEquals(2, sweepOldMpvSubtitleFiles(dir, now))

        assertFalse(oldMpv.exists())
        assertFalse(oldSync.exists())
        assertTrue(freshMpv.exists())
        assertTrue(external.exists())
        dir.deleteRecursively()
    }

    @Test
    fun `a missing folder is fine`() {
        assertEquals(0, sweepOldMpvSubtitleFiles(File("does-not-exist-${System.nanoTime()}"), 0L))
    }
}
