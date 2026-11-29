package com.nuvio.tv.ui.screens.player

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.ContinuationInterceptor

class AudioPathRowTest {

    @Test
    fun aPcmTrackIsHeldBack_onlyWhileIecIsAboutToOpen() {
        assertTrue(holdPcmAudioPath(pcm = true, iecOpenPending = true))
        assertFalse(holdPcmAudioPath(pcm = true, iecOpenPending = false))
        assertFalse(holdPcmAudioPath(pcm = false, iecOpenPending = true))
    }

    @Test
    fun noRowYet_isWritten() {
        assertTrue(audioPathRowDue(rowWritten = false, rowFromIec = false, iecActive = false))
        assertTrue(audioPathRowDue(rowWritten = false, rowFromIec = false, iecActive = true))
    }

    @Test
    fun aPcmRowFromBeforeIecTookOver_isWrittenAgain() {
        assertTrue(audioPathRowDue(rowWritten = true, rowFromIec = false, iecActive = true))
    }

    @Test
    fun theTrackInitRow_staysWhenIecIsNotCarryingTheSound() {
        assertFalse(audioPathRowDue(rowWritten = true, rowFromIec = false, iecActive = false))
    }

    @Test
    fun anIecRow_isNotWrittenTwice() {
        assertFalse(audioPathRowDue(rowWritten = true, rowFromIec = true, iecActive = true))
    }

    @Test
    fun theCard_takesTheIecRowWrittenAfterTheFirstFrame() {
        assertEquals(
            IEC,
            audioPathForCardAtClose(saved = PCM, atClose = IEC, rowFromIec = true)
        )
    }

    @Test
    fun theCard_keepsItsOwnPathOtherwise() {
        assertEquals(PCM, audioPathForCardAtClose(saved = PCM, atClose = OTHER, rowFromIec = false))
        assertEquals(PCM, audioPathForCardAtClose(saved = PCM, atClose = null, rowFromIec = true))
        assertEquals(IEC, audioPathForCardAtClose(saved = IEC, atClose = IEC, rowFromIec = true))
    }

    @Test
    fun anEmptyCard_isFilledAtClose() {
        assertEquals(OTHER, audioPathForCardAtClose(saved = null, atClose = OTHER, rowFromIec = false))
        assertNull(audioPathForCardAtClose(saved = null, atClose = null, rowFromIec = false))
    }

    @Test
    fun trackerCalls_leaveTheScreenThreadOnlyWhenAsked() {
        val exit = scrobbleDispatchContext(offMain = true)
        assertSame(Dispatchers.Default, exit[ContinuationInterceptor])
        assertSame(NonCancellable, exit[Job])

        val inline = scrobbleDispatchContext(offMain = false)
        assertNull(inline[ContinuationInterceptor])
        assertSame(NonCancellable, inline[Job])
    }

    private companion object {
        const val PCM = "DTS-HD MA → PCM decode (48 kHz, 6ch)"
        const val IEC = "DTS-HD MA → Passthrough, IEC 61937 (DTS-HD MA) (48 kHz, 6ch)"
        const val OTHER = "DTS-HD MA → Passthrough (DTS-HD) (48 kHz, 6ch)"
    }
}
