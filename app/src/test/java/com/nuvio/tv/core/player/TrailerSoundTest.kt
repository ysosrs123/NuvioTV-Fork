package com.nuvio.tv.core.player

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrailerSoundTest {
    private var parameters = TrackSelectionParameters.Builder().setPreferredTextLanguage("en").build()
    private val player = mockk<Player>(relaxed = true) {
        every { trackSelectionParameters } answers { parameters }
        every { trackSelectionParameters = any() } answers { parameters = firstArg() }
    }

    private fun soundOff() = C.TRACK_TYPE_AUDIO in parameters.disabledTrackTypes

    @Test fun `a muted trailer has no sound track`() {
        player.applyTrailerVolume(0f)
        assertTrue(soundOff())
        verify { player.volume = 0f }
    }

    @Test fun `the sound track comes back with the volume`() {
        player.applyTrailerVolume(0f)
        player.applyTrailerVolume(0.4f)
        assertFalse(soundOff())
        verify { player.volume = 0.4f }
    }

    @Test fun `other track choices stay as they were`() {
        player.applyTrailerVolume(0f)
        assertEquals(listOf("en"), parameters.preferredTextLanguages.toList())
        assertEquals(setOf(C.TRACK_TYPE_AUDIO), parameters.disabledTrackTypes.toSet())
    }

    @Test fun `the same state never selects tracks again`() {
        player.applyTrailerVolume(1f)
        player.applyTrailerVolume(0.4f)
        verify(exactly = 0) { player.trackSelectionParameters = any() }
    }
}
