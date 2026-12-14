package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.domain.model.GlassTintMode
import com.nuvio.tv.domain.model.GlintRing
import com.nuvio.tv.domain.model.VisualStyle
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiDefaultsUpgradeTest {
    private class Box(var done: Int = 0, val profiles: MutableList<Int> = mutableListOf(1, 2)) {
        var appearanceKept = 0
        var testBuildKept = 0
        val profilesKept = mutableListOf<Int>()

        suspend fun start(firstInstall: Long, lastUpdate: Long) = UiDefaultsUpgrade.upgradeOnce(
            doneVersion = done,
            markDone = { done = UiDefaultsUpgrade.VERSION },
            firstInstallTime = firstInstall,
            lastUpdateTime = lastUpdate,
            profileIds = { profiles.toList() },
            keepAppearance = { appearanceKept++ },
            keepTestBuildAppearance = { testBuildKept++ },
            keepProfile = { profilesKept += it }
        )
    }

    @Test
    fun `a box that already ran the arc 6 1 test build step keeps Obsidian and its ring, once`() = runBlocking {
        val box = Box(done = 1)
        box.start(firstInstall = 1_000L, lastUpdate = 9_000L)
        assertEquals(1, box.testBuildKept)
        assertEquals(0, box.appearanceKept)
        assertTrue(box.profilesKept.isEmpty())
        assertEquals(UiDefaultsUpgrade.VERSION, box.done)
        box.start(firstInstall = 1_000L, lastUpdate = 20_000L)
        assertEquals(1, box.testBuildKept)

        val fresh61 = Box(done = 1)
        fresh61.start(firstInstall = 5_000L, lastUpdate = 5_000L)
        assertEquals(1, fresh61.testBuildKept)
    }

    @Test
    fun `the test build step writes Obsidian and the ring that follows the look, and keeps what was chosen`() {
        val untouched = mutablePreferencesOf()
        V2AppearancePreferenceStore.keepTestBuildDefaults(untouched)
        val kept = V2AppearancePreferenceStore.decode(untouched)
        assertEquals(VisualStyle.OBSIDIAN, kept.visualStyle)
        assertNull(kept.glintRing)

        val chosen = mutablePreferencesOf(
            stringPreferencesKey("visual_style") to "PURE_BLACK",
            stringPreferencesKey("glint_ring") to "STREAK"
        )
        V2AppearancePreferenceStore.keepTestBuildDefaults(chosen)
        val mine = V2AppearancePreferenceStore.decode(chosen)
        assertEquals(VisualStyle.PURE_BLACK, mine.visualStyle)
        assertEquals(GlintRing.STREAK, mine.glintRing)
    }

    @Test
    fun `a fresh install starts on Liquid Glass with the Prism ring`() = runBlocking {
        val box = Box()
        box.start(firstInstall = 5_000L, lastUpdate = 5_000L)
        assertEquals(0, box.testBuildKept)
        assertEquals(0, box.appearanceKept)
        val looks = V2AppearancePreferenceStore.decode(mutablePreferencesOf())
        assertEquals(VisualStyle.LIQUID_GLASS, looks.visualStyle)
        assertEquals(GlintRing.PRISM, looks.glintRing)
    }

    @Test
    fun `only a box installed before this update keeps its previous look`() {
        assertFalse(UiDefaultsUpgrade.keepsPrevious(firstInstallTime = 1_000L, lastUpdateTime = 1_000L))
        assertTrue(UiDefaultsUpgrade.keepsPrevious(firstInstallTime = 1_000L, lastUpdateTime = 9_000L))
    }

    @Test
    fun `it runs once, later updates and later starts never write again`() = runBlocking {
        val box = Box()
        box.start(firstInstall = 1_000L, lastUpdate = 9_000L)
        assertEquals(1, box.appearanceKept)
        assertEquals(listOf(1, 2), box.profilesKept)
        box.start(firstInstall = 1_000L, lastUpdate = 20_000L)
        box.start(firstInstall = 1_000L, lastUpdate = 30_000L)
        assertEquals(1, box.appearanceKept)
        assertEquals(listOf(1, 2), box.profilesKept)
    }

    @Test
    fun `a profile made after the update gets the new defaults`() = runBlocking {
        val box = Box()
        box.start(firstInstall = 1_000L, lastUpdate = 9_000L)
        box.profiles += 3
        box.start(firstInstall = 1_000L, lastUpdate = 9_000L)
        assertFalse(3 in box.profilesKept)
    }

    @Test
    fun `a fresh install writes nothing, so a restored backup keeps its values and the rest is new`() = runBlocking {
        val box = Box()
        box.start(firstInstall = 5_000L, lastUpdate = 5_000L)
        assertEquals(0, box.appearanceKept)
        assertTrue(box.profilesKept.isEmpty())
        assertEquals(UiDefaultsUpgrade.VERSION, box.done)

        val restored = mutablePreferencesOf(stringPreferencesKey("visual_style") to "PURE_BLACK")
        val looks = V2AppearancePreferenceStore.decode(restored)
        assertEquals(VisualStyle.PURE_BLACK, looks.visualStyle)
        assertEquals(GlassTintMode.NEUTRAL, looks.glassTintMode)
    }

    @Test
    fun `an updated box keeps the old look for what it never chose, and its own choices stay`() {
        val untouched = mutablePreferencesOf()
        V2AppearancePreferenceStore.keepPreviousDefaults(untouched)
        val kept = V2AppearancePreferenceStore.decode(untouched)
        assertEquals(VisualStyle.CINEMATIC_GLASS, kept.visualStyle)
        assertEquals(GlassTintMode.NEUTRAL, kept.glassTintMode)
        assertNull(kept.glintRing)

        val chosen = mutablePreferencesOf(
            stringPreferencesKey("visual_style") to "PURE_BLACK",
            stringPreferencesKey("glint_ring") to "LIQUID"
        )
        V2AppearancePreferenceStore.keepPreviousDefaults(chosen)
        val mine = V2AppearancePreferenceStore.decode(chosen)
        assertEquals(VisualStyle.PURE_BLACK, mine.visualStyle)
        assertEquals(GlassTintMode.NEUTRAL, mine.glassTintMode)
        assertEquals(GlintRing.LIQUID, mine.glintRing)
    }
}
