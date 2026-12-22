package com.nuvio.tv.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.ExperienceMode
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ExperienceModeStateTest {
    private class MemoryStore(initial: Preferences = emptyPreferences()) : DataStore<Preferences> {
        override val data = MutableStateFlow(initial)
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }

    private val essential = mutablePreferencesOf(
        stringPreferencesKey("mode") to ExperienceMode.ESSENTIAL.name,
        booleanPreferencesKey("essential_chosen") to true
    )

    @Test
    fun `mode starts loading, then holds the stored mode and follows a profile switch`() {
        val scope = TestScope(StandardTestDispatcher())
        val active = MutableStateFlow(1)
        val manager = mockk<ProfileManager> { every { activeProfileId } returns active }
        val factory = mockk<ProfileDataStoreFactory> {
            every { get(1, ExperienceModeDataStore.FEATURE) } returns MemoryStore()
            every { get(2, ExperienceModeDataStore.FEATURE) } returns MemoryStore(essential)
        }
        val store = ExperienceModeDataStore(factory, manager, scope.backgroundScope)

        assertEquals(ExperienceModeLoad.Loading, store.modeState.value)
        scope.runCurrent()
        assertEquals(ExperienceModeLoad.Loaded(ExperienceMode.ADVANCED), store.modeState.value)
        active.value = 2
        scope.runCurrent()
        assertEquals(ExperienceModeLoad.Loaded(ExperienceMode.ESSENTIAL), store.modeState.value)
    }

    @Test
    fun `settings opens with the mode already held, not a blank first frame`() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val source = File(root, "com/nuvio/tv/ui/screens/settings/SettingsScreen.kt").readText()
        assertTrue(source.contains("modeState.collectAsStateWithLifecycle("))
        assertTrue(source.contains("initialValue = experienceModeViewModel.modeState.value"))
    }
}
