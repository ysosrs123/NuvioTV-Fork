package com.nuvio.tv.launcher

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** App-list logic cases; startup and repair cases live in LauncherStartupTest. */
class LauncherLogicTest {
    private fun tile(id: String, label: String = id, pkg: String = id.substringBefore('/'), aliases: Set<String> = emptySet()) =
        TvTile(id, label, pkg, Intent(), aliases)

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
