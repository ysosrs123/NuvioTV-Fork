package com.nuvio.tv.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.streams.StreamBadgeSettings
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TidySourceCardsSettingTest {
    private class MemoryStore : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }

    private val prefs = MemoryStore()
    private val key = booleanPreferencesKey("tidy_source_cards")
    private val store = StreamBadgeSettingsDataStore(
        mockk<ProfileDataStoreFactory> { every { get(any(), any()) } returns prefs },
        mockk<ProfileManager> { every { activeProfileId } returns MutableStateFlow(1) }
    )

    @Test
    fun `saving the badges page chooses nothing for the viewer`() = runBlocking {
        store.setSettings(StreamBadgeSettings(showAddonLogo = false))
        assertEquals(false, prefs.data.value[booleanPreferencesKey("show_addon_logo")])
        assertNull(prefs.data.value[key])
    }

    @Test
    fun `a choice stays when the badges page is saved`() = runBlocking {
        store.setTidyCards(false)
        store.setSettings(StreamBadgeSettings(showAddonLogo = false))
        assertEquals(false, prefs.data.value[key])
        store.setSettings(StreamBadgeSettings(tidyCards = true))
        assertEquals(true, prefs.data.value[key])
    }

    @Test
    fun `Automatic is nothing stored, and can be chosen again`() = runBlocking {
        store.setTidyCards(true)
        assertEquals(true, prefs.data.value[key])
        store.setTidyCards(null)
        assertNull(prefs.data.value[key])
        assertNull(store.settings.first { it.tidyCards == null }.tidyCards)
    }
}
