package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RecoveryStepNoteTest {

    @Test
    fun lineNamesTheStepAndTheReason() {
        assertEquals("recovery step=next_source", RecoveryStepNote.line(RecoveryStepNote.NEXT_SOURCE))
        assertEquals(
            "recovery step=to_mpv reason=reader-crash",
            RecoveryStepNote.line(RecoveryStepNote.TO_MPV, "reader-crash")
        )
        assertEquals(
            "recovery step=to_mpv reason=ERROR_CODE_DECODING_FAILED",
            RecoveryStepNote.line(RecoveryStepNote.TO_MPV, "ERROR_CODE_DECODING_FAILED")
        )
    }

    @Test
    fun reasonCannotCarryALinkOrAName() {
        val line = RecoveryStepNote.line(RecoveryStepNote.TO_MPV, "https://host.example/dl/Some.Film.2020.mkv?token=abc")
        assertFalse(line.contains("://"))
        assertFalse(line.contains("."))
        assertFalse(line.contains("/"))
        assertFalse(line.contains("?"))
        assertEquals("recovery step=same_link_rebuild", RecoveryStepNote.line(RecoveryStepNote.SAME_LINK_REBUILD, " ./?"))
    }
}
