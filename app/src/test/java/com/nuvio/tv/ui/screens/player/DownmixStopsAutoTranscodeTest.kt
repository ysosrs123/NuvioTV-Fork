package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.data.local.AudioOutputChannels
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownmixStopsAutoTranscodeTest {

    @Test
    fun stereoDownmix_stopsTheAutoTranscode() {
        assertTrue(downmixStopsAutoTranscode(true, AudioOutputChannels.CHANNELS_2_0))
    }

    @Test
    fun surroundDownmix_keepsTheAutoTranscode() {
        AudioOutputChannels.values()
            .filter { it.channelCount > 2 }
            .forEach { assertFalse(it.name, downmixStopsAutoTranscode(true, it)) }
    }

    @Test
    fun downmixOff_neverStopsTheAutoTranscode() {
        AudioOutputChannels.values()
            .forEach { assertFalse(it.name, downmixStopsAutoTranscode(false, it)) }
    }
}
