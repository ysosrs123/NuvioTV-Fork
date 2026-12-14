package com.nuvio.tv.ui.screens.detail

import com.nuvio.tv.data.local.DetailButtonLabels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailActionLabelsTest {
    @Test fun `round icon buttons need the Arc look and the On focus setting`() {
        assertTrue(detailActionsIconOnly(DetailButtonLabels.ON_FOCUS, arcLook = true))
        assertFalse(detailActionsIconOnly(DetailButtonLabels.ALWAYS, arcLook = true))
        assertFalse(detailActionsIconOnly(DetailButtonLabels.ON_FOCUS, arcLook = false))
        assertFalse(detailActionsIconOnly(DetailButtonLabels.ALWAYS, arcLook = false))
    }

    @Test fun `only the selected round button shows its name`() {
        assertEquals("Mark as watched", detailActionCaption("Mark as watched", iconOnly = true, focused = true))
        assertNull(detailActionCaption("Mark as watched", iconOnly = true, focused = false))
    }

    @Test fun `buttons that already show their name draw no caption`() {
        assertNull(detailActionCaption("Rate", iconOnly = false, focused = true))
    }

    @Test fun `a round button that is on fills, a named one does not`() {
        assertTrue(detailActionShowsOn(on = true, iconOnly = true))
        assertFalse(detailActionShowsOn(on = false, iconOnly = true))
        assertFalse(detailActionShowsOn(on = true, iconOnly = false))
    }

    @Test fun `long German and Arabic names are passed through whole`() {
        assertEquals("Zur Bibliothek hinzuf\u00fcgen", detailActionCaption("Zur Bibliothek hinzuf\u00fcgen", iconOnly = true, focused = true))
        assertEquals("\u0625\u0636\u0627\u0641\u0629 \u0644\u0644\u0645\u0643\u062a\u0628\u0629", detailActionCaption("\u0625\u0636\u0627\u0641\u0629 \u0644\u0644\u0645\u0643\u062a\u0628\u0629", iconOnly = true, focused = true))
    }
}
