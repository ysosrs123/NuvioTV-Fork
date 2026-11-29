package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RangeMismatchNoteTest {

    private fun note(asked: Long, contentRange: String?) = LoggingDataSource.rangeMismatchNote(
        asked,
        if (contentRange == null) emptyMap() else mapOf("content-range" to listOf(contentRange))
    )

    @Test
    fun answerThatStartsElsewhere_isNoted() {
        assertEquals(
            "range_mismatch asked=15000000 got=508000000 total=1895493343",
            note(15_000_000L, "bytes 508000000-1895493342/1895493343")
        )
        assertEquals("range_mismatch asked=7241 got=0 total=1000", note(7241L, "bytes 0-999/1000"))
    }

    @Test
    fun rightOrMissingRange_isQuiet() {
        assertNull(note(48_445_138L, "bytes 48445138-1765093071/1765093072"))
        assertNull(note(0L, null))
        assertNull(note(100L, null))
        assertNull(note(100L, "bytes */1000"))
    }
}
