package com.nuvio.tv.data.local

import com.nuvio.tv.core.backup.BackupCatalog
import com.nuvio.tv.core.backup.BackupPart
import com.nuvio.tv.core.backup.BackupStoreKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerControlsHideTest {
    @Test fun `nothing stored keeps the old eight seconds`() {
        assertEquals(8, PlayerControlsHide.sanitize(null))
        assertEquals(8_000L, PlayerControlsHide.delayMs(PlayerSettings().controlsHideSeconds))
    }

    @Test fun `every choice is kept as picked`() {
        PlayerControlsHide.choicesSeconds.forEach { assertEquals(it, PlayerControlsHide.sanitize(it)) }
        assertEquals(3_000L, PlayerControlsHide.delayMs(3))
        assertEquals(12_000L, PlayerControlsHide.delayMs(12))
    }

    @Test fun `a value that is not a choice falls back to the default`() {
        assertEquals(8, PlayerControlsHide.sanitize(0))
        assertEquals(8, PlayerControlsHide.sanitize(-5))
        assertEquals(8, PlayerControlsHide.sanitize(7))
        assertEquals(8, PlayerControlsHide.sanitize(600))
    }

    @Test fun `the default is one of the choices`() {
        assertTrue(PlayerControlsHide.DEFAULT_SECONDS in PlayerControlsHide.choicesSeconds)
    }

    @Test fun `the skip bar stays on by default`() {
        assertTrue(PlayerSettings().skipBarEnabled)
    }

    @Test fun `with the skip bar off a tap shows nothing`() {
        assertFalse(PlayerControlsHide.skipBarShows(enabled = false, held = false, alreadyShown = false))
    }

    @Test fun `with the skip bar off a held button still shows the bar`() {
        assertTrue(PlayerControlsHide.skipBarShows(enabled = false, held = true, alreadyShown = false))
    }

    @Test fun `a bar already up from a hold stays for the release`() {
        assertTrue(PlayerControlsHide.skipBarShows(enabled = false, held = false, alreadyShown = true))
    }

    @Test fun `with the skip bar on every tap shows it`() {
        assertTrue(PlayerControlsHide.skipBarShows(enabled = true, held = false, alreadyShown = false))
    }

    @Test fun `both settings go into the settings backup`() {
        val player = requireNotNull(BackupCatalog.spec(BackupStoreKind.PROFILE_STORE, "player_settings"))
        assertEquals(BackupPart.SETTINGS, BackupCatalog.partFor(player, "player_controls_hide_seconds"))
        assertEquals(BackupPart.SETTINGS, BackupCatalog.partFor(player, "player_skip_bar_enabled"))
    }
}
