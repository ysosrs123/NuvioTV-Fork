package com.nuvio.tv.ui.v2.profile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PickerWallSwitchTest {
    @Test fun `switched on the picker reads the focused profile's posters`() {
        assertEquals(3, pickerWallProfileId(showPosters = true, profileId = 3))
        assertNull(pickerWallProfileId(showPosters = true, profileId = null))
    }

    @Test fun `switched off the picker reads no profile's posters`() {
        assertNull(pickerWallProfileId(showPosters = false, profileId = 3))
        assertNull(pickerWallProfileId(showPosters = false, profileId = null))
    }
}
