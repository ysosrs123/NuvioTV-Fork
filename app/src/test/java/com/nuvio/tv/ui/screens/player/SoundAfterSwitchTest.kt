package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.exoplayer.ExoPlayer
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test

class SoundAfterSwitchTest {
    private val builder = mockk<TrackSelectionParameters.Builder>()
    private val parameters = mockk<TrackSelectionParameters>()
    private val withSound = mockk<TrackSelectionParameters>()
    private val player = mockk<ExoPlayer>(relaxed = true)
    private val controller = mockk<PlayerRuntimeController>(relaxed = true)

    init {
        every { player.trackSelectionParameters } returns parameters
        every { parameters.buildUpon() } returns builder
        every { builder.setTrackTypeDisabled(any(), any()) } returns builder
        every { builder.build() } returns withSound
        every { controller._exoPlayer } returns player
    }

    @Test
    fun `a source change during a switch gives the new film its sound`() {
        every { controller.afrAudioQuiesced } returns true
        controller.returnSoundAfterSwitch()
        verify(exactly = 1) { builder.setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false) }
        verify(exactly = 1) { player.trackSelectionParameters = withSound }
        verify(exactly = 1) { controller.afrAudioQuiesced = false }
    }

    @Test
    fun `sound that was never off for a switch is left alone`() {
        every { controller.afrAudioQuiesced } returns false
        controller.returnSoundAfterSwitch()
        verify(exactly = 0) { player.trackSelectionParameters = any() }
    }

    @Test
    fun `without a player only the mark goes`() {
        every { controller.afrAudioQuiesced } returns true
        every { controller._exoPlayer } returns null
        controller.returnSoundAfterSwitch()
        verify(exactly = 1) { controller.afrAudioQuiesced = false }
        verify(exactly = 0) { player.trackSelectionParameters = any() }
    }
}
