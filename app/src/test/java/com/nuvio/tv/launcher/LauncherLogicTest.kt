package com.nuvio.tv.launcher

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Startup and repair cases are adapted from ReSeq's LauncherStartupTest (abbaskip/Nuvio-ReSeq, GPL-3.0). */
class LauncherLogicTest {
    private fun tile(id: String, label: String = id, pkg: String = id.substringBefore('/'), aliases: Set<String> = emptySet()) =
        TvTile(id, label, pkg, Intent(), aliases)

    @Test fun aSlowBootCanUseTheServiceOnceAfterAndroidBlockedTheReceiver() {
        val startup = HomeStartup()
        assertTrue(startup.onBootCompleted(true, true, false, 75_000))
        assertTrue(startup.onServiceConnected(true, true, 80_000))
        assertFalse(startup.onServiceConnected(true, true, 81_000))
        val stale = HomeStartup()
        assertTrue(stale.onBootCompleted(true, true, false, 75_000))
        assertFalse(stale.onServiceConnected(true, true, 135_000))
        val opened = HomeStartup()
        assertTrue(opened.onBootCompleted(true, true, false, 75_000))
        opened.onResume()
        assertFalse(opened.onServiceConnected(true, true, 80_000))
    }

    @Test fun serviceCanCatchMissedHomeWindowButBootCannotReopenAfterResume() {
        val startup = HomeStartup()
        assertTrue(startup.onServiceConnected(true, true, 30_000))
        assertFalse(startup.onServiceConnected(true, true, 31_000))
        startup.onResume()
        assertFalse(startup.onBootCompleted(true, true, false))
    }

    @Test fun bothPathsRespectStartupPreferencesAndDefaultHome() {
        val startup = HomeStartup()
        assertFalse(startup.onServiceConnected(false, true, 20_000))
        assertFalse(startup.onServiceConnected(true, false, 20_000))
        assertFalse(startup.onBootCompleted(false, true, false))
        assertFalse(startup.onBootCompleted(true, false, false))
        assertFalse(startup.onBootCompleted(true, true, true))
    }

    @Test fun onlyOfferRepairForAnOptedInInactiveOverride() {
        assertTrue(needsHomeRepair(true, true, false, false, false))
        assertFalse(needsHomeRepair(false, true, false, false, false))
        assertFalse(needsHomeRepair(true, false, false, false, false))
        assertFalse(needsHomeRepair(true, true, true, false, false))
        assertFalse(needsHomeRepair(true, true, false, true, false))
        assertFalse(needsHomeRepair(true, true, false, false, true))
    }

    @Test fun tvEntryWinsAndKeepsThePhoneEntryAsAlias() {
        val merged = mergeLaunchTargets(
            tv = listOf(tile("com.netflix/Tv", "Netflix"), tile("com.tvonly/Main", "TV only")),
            standard = listOf(tile("com.netflix/Phone", "Netflix"), tile("com.phone/Main", "Phone app"))
        )
        assertEquals(listOf("com.netflix/Tv", "com.phone/Main", "com.tvonly/Main"), merged.map { it.id })
        assertTrue(merged.first().matches("com.netflix/Phone"))
    }

    @Test fun savedOrderComesFirstAndNewAppsGoLast() {
        val tiles = listOf(tile("a/A"), tile("b/B"), tile("c/C"), tile("d/D", aliases = setOf("d/Old")))
        val ordered = orderedShortcuts(tiles, listOf("c/C", "d/Old", "a/A"))
        assertEquals(listOf("c/C", "d/D", "a/A", "b/B"), ordered.map { it.id })
    }

    @Test fun moveShortcutClampsToTheRow() {
        val tiles = listOf(tile("a/A"), tile("b/B"), tile("c/C"))
        assertEquals(listOf("b/B", "c/C", "a/A"), moveShortcut(tiles, "a/A", 2).map { it.id })
        assertEquals(listOf("c/C", "a/A", "b/B"), moveShortcut(tiles, "c/C", -5).map { it.id })
        assertEquals(tiles, moveShortcut(tiles, "missing/X", 1))
    }
}
