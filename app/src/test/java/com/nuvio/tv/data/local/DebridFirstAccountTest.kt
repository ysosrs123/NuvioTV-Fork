package com.nuvio.tv.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.nuvio.tv.core.debrid.DebridProviders
import com.nuvio.tv.core.profile.ProfileManager
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DebridFirstAccountTest {
    private class MemoryStore : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }

    private val store = MemoryStore()
    private val settings = DebridSettingsDataStore(
        mockk { every { get(any(), any()) } returns store },
        mockk<ProfileManager> { every { activeProfileId } returns MutableStateFlow(1) }
    )

    private suspend fun plays() = settings.settings.first().canResolvePlayableLinks

    @Test
    fun `the first account can be played from at once`() = runTest {
        assertFalse(plays())
        settings.setProviderApiKey(DebridProviders.TORBOX_ID, "key")
        assertTrue(plays())
    }

    @Test
    fun `a switch turned off stays off for a second account or a new key`() = runTest {
        settings.setProviderApiKey(DebridProviders.TORBOX_ID, "key")
        settings.setEnabled(false)
        settings.setProviderApiKey(DebridProviders.REAL_DEBRID_ID, "other")
        assertFalse(plays())
        settings.setProviderApiKey(DebridProviders.TORBOX_ID, "newer")
        assertFalse(plays())
    }

    @Test
    fun `a key from another box leaves the switch alone`() = runTest {
        settings.setProviderApiKey(DebridProviders.TORBOX_ID, "key", signedInHere = false)
        assertFalse(plays())
        settings.setEnabled(true)
        settings.setProviderApiKey(DebridProviders.TORBOX_ID, "newer", signedInHere = false)
        assertTrue(plays())
    }

    @Test
    fun `signing out turns it off and signing in again turns it on`() = runTest {
        settings.setProviderApiKey(DebridProviders.TORBOX_ID, "key")
        settings.setProviderApiKey(DebridProviders.TORBOX_ID, "")
        assertFalse(plays())
        settings.setProviderApiKey(DebridProviders.TORBOX_ID, "key")
        assertTrue(plays())
    }
}
