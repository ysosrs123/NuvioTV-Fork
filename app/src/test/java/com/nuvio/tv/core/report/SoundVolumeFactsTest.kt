package com.nuvio.tv.core.report

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SoundVolumeFactsTest {
    @Test fun `volume, range and mute state`() {
        assertEquals("9 of 15, not muted", SoundVolumeFacts.volumeText(9, 15, false))
        assertEquals("0 of 15, muted", SoundVolumeFacts.volumeText(0, 15, true))
        assertEquals("4", SoundVolumeFacts.volumeText(4, 0, null))
    }

    @Test fun `no volume gives no fact`() {
        assertNull(SoundVolumeFacts.volumeText(null, 15, false))
        assertNull(SoundVolumeFacts.volumeText(-1, 15, false))
    }
}
