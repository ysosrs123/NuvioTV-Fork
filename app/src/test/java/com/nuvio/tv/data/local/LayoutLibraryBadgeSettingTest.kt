package com.nuvio.tv.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import com.nuvio.tv.core.profile.ProfileManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutLibraryBadgeSettingTest {
    private fun store(prefs: Preferences): LayoutPreferenceDataStore {
        val manager = mockk<ProfileManager> { every { activeProfileId } returns MutableStateFlow(1) }
        val factory = mockk<ProfileDataStoreFactory>()
        val flow = MutableStateFlow(prefs)
        every { factory.get(1, "layout_settings") } returns mockk<DataStore<Preferences>> { every { data } returns flow }
        return LayoutPreferenceDataStore(factory, manager)
    }

    @Test fun `the library badge is on until a profile turns it off`() = runTest {
        assertTrue(store(emptyPreferences()).showLibraryBadge.first())
    }

    @Test fun `a profile that turned the library badge off keeps it off`() = runTest {
        val savedOff = preferencesOf(booleanPreferencesKey("show_library_badge") to false)
        assertFalse(store(savedOff).showLibraryBadge.first())
    }

    @Test fun `a profile that turned the library badge on keeps it on`() = runTest {
        val savedOn = preferencesOf(booleanPreferencesKey("show_library_badge") to true)
        assertTrue(store(savedOn).showLibraryBadge.first())
    }
}
