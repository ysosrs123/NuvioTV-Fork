package com.nuvio.tv.ui.v2

import com.nuvio.tv.domain.model.DeviceUiPreferences
import com.nuvio.tv.domain.model.V2AppearancePreferences
import com.nuvio.tv.ui.v2.appearance.ResolvedAppearance
import com.nuvio.tv.ui.v2.scale.UiScaleDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class OutsidePlayerLookTest {
    private val page = AppWideLook(inPlayer = false, stoneTile = null, stoneOnBody = null, atmosHot = true)
    private val shown = ResolvedAppearance(DeviceUiPreferences(), V2AppearancePreferences(), UiScaleDecision(100, "test"))

    @Test
    fun `a page has its own look while the player still leaves`() {
        assertEquals(page, page.copy(inPlayer = true).outsidePlayer())
        assertEquals(shown, shown.copy(playbackActive = true).outsidePlayer())
    }

    @Test
    fun `without a player nothing changes`() {
        assertSame(page, page.outsidePlayer())
        assertSame(shown, shown.outsidePlayer())
    }
}
