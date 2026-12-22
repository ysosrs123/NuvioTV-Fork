package com.nuvio.tv.core.debrid

import com.nuvio.tv.domain.model.DebridStreamPreferences
import com.nuvio.tv.domain.model.DebridStreamResolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrashReleaseGroupsMigrationTest {

    @Test
    fun `groups rated well elsewhere are no longer shipped exclusions, the rest stay`() {
        val shipped = TrashReleaseGroups.EXCLUDED_GROUPS.map { it.lowercase() }.toSet()
        for (group in TrashReleaseGroups.REMOVED_FROM_EXCLUDED.values.flatten()) {
            assertFalse(group, group.lowercase() in shipped)
            assertFalse(group, DebridStreamPreferences().excludedReleaseGroups.any { it.equals(group, ignoreCase = true) })
        }
        for (kept in listOf("RARBG", "d3g", "ZigZag", "Pahe", "aXXo", "VisionXpert")) assertTrue(kept, kept.lowercase() in shipped)
    }

    @Test
    fun `saved version 2 settings lose Tigole and keep every other choice`() {
        val saved = DebridStreamPreferences(
            maxResults = 20,
            excludedResolutions = listOf(DebridStreamResolution.P720),
            excludedReleaseGroups = listOf("aXXo", "tigole", "YTS.MX", "MyOwnBadGroup"),
            trashDefaultsVersion = 2
        )
        val migrated = TrashReleaseGroups.migrate(saved)
        assertEquals(listOf("aXXo", "MyOwnBadGroup"), migrated.excludedReleaseGroups)
        assertEquals(20, migrated.maxResults)
        assertEquals(listOf(DebridStreamResolution.P720), migrated.excludedResolutions)
        assertEquals(TrashReleaseGroups.DEFAULTS_VERSION, migrated.trashDefaultsVersion)
    }

    @Test
    fun `a viewer who adds Tigole back after the update keeps it`() {
        val current = DebridStreamPreferences(
            excludedReleaseGroups = listOf("Tigole"),
            trashDefaultsVersion = TrashReleaseGroups.DEFAULTS_VERSION
        )
        assertEquals(current, TrashReleaseGroups.migrate(current))
    }

    @Test
    fun `settings from before version 2 are still replaced by the defaults`() {
        val old = DebridStreamPreferences(maxResults = 3, trashDefaultsVersion = 1)
        val migrated = TrashReleaseGroups.migrate(old)
        assertEquals(DebridStreamPreferences().maxResults, migrated.maxResults)
        assertTrue(migrated.excludedReleaseGroups.none { it.equals("Tigole", ignoreCase = true) })
    }
}
