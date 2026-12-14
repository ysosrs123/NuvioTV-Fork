package com.nuvio.tv.data.local

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceTidyUpgradeTest {
    private class Box(val themes: MutableMap<Int, String?>, val active: Int) {
        var done = 0
        val tidiedWith = mutableListOf<String?>()

        suspend fun start() = AppearanceTidyUpgrade.upgradeOnce(
            doneVersion = done,
            markDone = { done = AppearanceTidyUpgrade.VERSION },
            activeProfile = { active },
            profileIds = { themes.keys.toList() },
            storedTheme = { themes[it] },
            tidyAppearance = { tidiedWith += it },
            settleTheme = { id -> if (themes[id] == "GLASS" || themes[id] == "OBSIDIAN") themes[id] = "SILVER" }
        )
    }

    @Test
    fun `the look moves with the theme of the profile in use, then every old theme becomes Silver`() = runBlocking {
        val box = Box(mutableMapOf(1 to "OCEAN", 2 to "OBSIDIAN", 3 to "GLASS", 4 to null), active = 2)
        box.start()
        assertEquals(listOf<String?>("OBSIDIAN"), box.tidiedWith)
        assertEquals(mapOf(1 to "OCEAN", 2 to "SILVER", 3 to "SILVER", 4 to null), box.themes)
        assertEquals(AppearanceTidyUpgrade.VERSION, box.done)
    }

    @Test
    fun `a restored backup clears the marker, so it runs again`() = runBlocking {
        val box = Box(mutableMapOf(1 to "GLASS"), active = 1)
        box.start()
        box.themes[1] = "GLASS"
        box.done = 0
        box.start()
        assertEquals(2, box.tidiedWith.size)
        assertEquals("SILVER", box.themes[1])
    }

    @Test
    fun `it runs once`() = runBlocking {
        val box = Box(mutableMapOf(1 to "GLASS"), active = 1)
        box.start()
        box.start()
        assertEquals(1, box.tidiedWith.size)
        assertTrue(box.done >= AppearanceTidyUpgrade.VERSION)
    }
}
