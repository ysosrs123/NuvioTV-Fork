package com.nuvio.tv.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArcExitNoteTest {

    @Test
    fun partsAreJoinedInKeyOrder() {
        val text = String(ArcExitNote.summary(sortedMapOf("sync" to "ffmpeg-lib-ac3 audio/ac3", "a" to "x")), Charsets.UTF_8)
        assertEquals("a=x; sync=ffmpeg-lib-ac3 audio/ac3", text)
    }

    @Test
    fun aLongNoteIsCutTo128BytesWithoutSplittingACharacter() {
        val bytes = ArcExitNote.summary(mapOf("sync" to "\u00e9".repeat(100)))
        assertTrue(bytes.size <= 128)
        assertEquals(String(bytes, Charsets.UTF_8).toByteArray(Charsets.UTF_8).size, bytes.size)
    }

    @Test
    fun theReportLineNamesWhatWasRunning() {
        assertEquals("Running at exit: sync=c2.android.aac.decoder audio/mp4a-latm",
            ArcExitNote.line("sync=c2.android.aac.decoder audio/mp4a-latm".toByteArray()))
        assertNull(ArcExitNote.line(ByteArray(0)))
        assertNull(ArcExitNote.line(null))
    }
}
