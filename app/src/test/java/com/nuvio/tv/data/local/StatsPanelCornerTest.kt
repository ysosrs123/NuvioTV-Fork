package com.nuvio.tv.data.local

import com.nuvio.tv.core.backup.BackupCatalog
import com.nuvio.tv.core.backup.BackupPart
import com.nuvio.tv.core.backup.BackupStoreKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsPanelCornerTest {
    @Test fun `nothing stored keeps the panel top right`() {
        assertEquals(StatsPanelCorner.TOP_END, StatsPanelCorner.fromKey(null))
        assertEquals(StatsPanelCorner.TOP_END, PlayerSettings().statsPanelCorner)
    }

    @Test fun `every corner reads back as saved`() {
        StatsPanelCorner.entries.forEach { assertEquals(it, StatsPanelCorner.fromKey(it.name)) }
    }

    @Test fun `an unknown value falls back to the default`() {
        assertEquals(StatsPanelCorner.DEFAULT, StatsPanelCorner.fromKey("MIDDLE"))
        assertEquals(StatsPanelCorner.DEFAULT, StatsPanelCorner.fromKey(""))
    }

    @Test fun `top and start follow the corner`() {
        assertTrue(StatsPanelCorner.TOP_END.isTop)
        assertTrue(StatsPanelCorner.TOP_START.isTop)
        assertFalse(StatsPanelCorner.BOTTOM_END.isTop)
        assertTrue(StatsPanelCorner.BOTTOM_START.isStart)
        assertFalse(StatsPanelCorner.TOP_END.isStart)
    }

    @Test fun `the name matches the corner the viewer sees`() {
        assertFalse(StatsPanelCorner.TOP_END.isOnLeft(rightToLeft = false))
        assertTrue(StatsPanelCorner.TOP_START.isOnLeft(rightToLeft = false))
        assertTrue(StatsPanelCorner.TOP_END.isOnLeft(rightToLeft = true))
        assertFalse(StatsPanelCorner.BOTTOM_START.isOnLeft(rightToLeft = true))
    }

    @Test fun `across the top is a top position of its own`() {
        assertTrue(StatsPanelCorner.ACROSS_TOP.isTop)
        assertTrue(StatsPanelCorner.ACROSS_TOP.isStrip)
        assertFalse(StatsPanelCorner.TOP_END.isStrip)
        assertEquals(StatsPanelCorner.ACROSS_TOP, StatsPanelCorner.fromKey("ACROSS_TOP"))
    }

    @Test fun `the corner is backed up with the player settings`() {
        val player = requireNotNull(BackupCatalog.spec(BackupStoreKind.PROFILE_STORE, "player_settings"))
        assertEquals(BackupPart.SETTINGS, BackupCatalog.partFor(player, "player_stats_panel_corner"))
    }
}
