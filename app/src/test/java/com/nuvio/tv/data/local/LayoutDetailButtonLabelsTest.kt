package com.nuvio.tv.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class LayoutDetailButtonLabelsTest {
    @Test fun `button labels are always shown until a profile picks On focus`() = runTest {
        val key = stringPreferencesKey("detail_button_labels")
        val active = MutableStateFlow(1)
        val manager = mockk<ProfileManager> { every { activeProfileId } returns active }
        val factory = mockk<ProfileDataStoreFactory>()
        val fresh = MutableStateFlow<Preferences>(emptyPreferences())
        val onFocus = MutableStateFlow<Preferences>(preferencesOf(key to "ON_FOCUS"))
        val damaged = MutableStateFlow<Preferences>(preferencesOf(key to "SOMETHING_ELSE"))
        every { factory.get(1, "layout_settings") } returns mockk<DataStore<Preferences>> { every { data } returns fresh }
        every { factory.get(2, "layout_settings") } returns mockk<DataStore<Preferences>> { every { data } returns onFocus }
        every { factory.get(3, "layout_settings") } returns mockk<DataStore<Preferences>> { every { data } returns damaged }
        val layout = LayoutPreferenceDataStore(factory, manager)
        assertEquals(DetailButtonLabels.ALWAYS, layout.detailButtonLabels.first())
        active.value = 2
        assertEquals(DetailButtonLabels.ON_FOCUS, layout.detailButtonLabels.first())
        active.value = 3
        assertEquals(DetailButtonLabels.ALWAYS, layout.detailButtonLabels.first())
        active.value = 1
        assertEquals(DetailButtonLabels.ALWAYS, layout.detailButtonLabels.first())
    }

    @Test fun `stored names map to their choice and anything else to Always`() {
        assertEquals(DetailButtonLabels.ON_FOCUS, DetailButtonLabels.from("ON_FOCUS"))
        assertEquals(DetailButtonLabels.ALWAYS, DetailButtonLabels.from("ALWAYS"))
        assertEquals(DetailButtonLabels.ALWAYS, DetailButtonLabels.from(null))
        assertEquals(DetailButtonLabels.ALWAYS, DetailButtonLabels.from(""))
    }
}
