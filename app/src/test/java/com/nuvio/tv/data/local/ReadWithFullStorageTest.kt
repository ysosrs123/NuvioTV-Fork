package com.nuvio.tv.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.TestPreferencesStore
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.player.LastPlaybackDiagnostics
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.streamrules.DeviceFactsSource
import com.nuvio.tv.core.streamrules.StreamRulesRepository
import com.nuvio.tv.core.streamrules.ViewingStyle
import com.nuvio.tv.core.sync.ProfileSettingsSyncStateStore
import com.nuvio.tv.domain.model.AuthState
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** A box without room: what is read must keep arriving although nothing can be saved. */
class ReadWithFullStorageTest {
    @Volatile private var problem: (() -> IOException)? = { IOException("write failed: ENOSPC (No space left on device)") }
    private val files = ConcurrentHashMap<String, TestPreferencesStore>()
    private val scopes = mutableListOf<CoroutineScope>()

    private val factory = mockk<ProfileDataStoreFactory> {
        every { get(any(), any()) } answers {
            val name = "${secondArg<String>()}_${firstArg<Int>()}"
            val file = file(name)
            DiskFullSafeDataStore(object : DataStore<Preferences> by file {
                override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                    val before = file.value
                    // As in the library: an edit that changes nothing doesn't touch the storage.
                    if (transform(before) != before) problem?.let { throw it() }
                    return file.updateData(transform)
                }
            }, name)
        }
    }
    private val active = MutableStateFlow(1)
    private val profiles = mockk<ProfileManager> { every { activeProfileId } returns active }

    private fun file(name: String) = files.computeIfAbsent(name) { TestPreferencesStore() }

    private fun <T : Any> tracked(owner: T, field: String): T = owner.also {
        scopes += it.javaClass.getDeclaredField(field).apply { isAccessible = true }.get(it) as CoroutineScope
    }

    private fun playerSettings() = tracked(PlayerSettingsDataStore(factory, profiles, mockk(relaxed = true)), "ioScope")

    @After
    fun tearDown() = scopes.forEach { it.cancel() }

    private suspend fun <T> soon(read: suspend () -> T): T = withTimeout(5_000) { read() }

    @Test
    fun `player settings are read although their upkeep can't be saved`() = runBlocking {
        for (kind in listOf("ENOSPC (No space left on device)", "EIO (I/O error)")) {
            problem = { IOException("write failed: $kind") }
            file("player_settings_1").let { it.updateData { preferencesOf(booleanPreferencesKey("use_libass") to true) } }
            val settings = playerSettings()
            assertTrue(kind, soon { settings.playerSettings.first() }.useLibass)
            assertTrue(kind, soon { settings.playerSettingsForProfile(1).first() }.useLibass)
            assertTrue(kind, soon { settings.runtimePlayerSettings.first() }.settings.useLibass)
            assertTrue(kind, soon { settings.useLibass.first() })
            assertEquals(kind, LastPlaybackDiagnostics.EMPTY, soon { settings.lastPlaybackDiagnosticsForProfile(1).first() })
        }
    }

    @Test
    fun `the upkeep is done by the next reader once there is room`() = runBlocking {
        file("player_settings_1").updateData { preferencesOf(booleanPreferencesKey("use_libass") to true) }
        val settings = playerSettings()
        soon { settings.playerSettings.first() }
        val done = booleanPreferencesKey("migration_vod_cache_back_buffer_zeroed_done")
        assertEquals(null, file("player_settings_1").value[done])
        problem = null
        soon { settings.playerSettings.first() }
        assertEquals(true, file("player_settings_1").value[done])
    }

    @Test
    fun `a failed save the viewer asked for still says so`() = runBlocking {
        val settings = playerSettings()
        try {
            settings.setDecoderPriority(2)
            fail("saved")
        } catch (_: StorageFullException) {
        }
    }

    @Test
    fun `an old value that can't be moved doesn't end the badges`() = runBlocking {
        val badges = """{"imports":[{"sourceUrl":"https://a.test/x.json","groups":[]}]}"""
        file("debrid_settings_1").updateData { preferencesOf(stringPreferencesKey("debrid_stream_badge_rules") to badges) }
        val store = tracked(StreamBadgeSettingsDataStore(factory, profiles), "scope")
        assertTrue(soon { store.settings.first() }.showFileSizeBadges)
        problem = null
        store.setShowFileSizeBadges(false)
        soon { store.settings.first { !it.showFileSizeBadges } }
        Unit
    }

    @Test
    fun `stream rules follow a new style after a start that couldn't be saved`() = runBlocking {
        val device = mockk<DeviceFactsSource> {
            every { facts } returns MutableStateFlow(null)
            coEvery { installedWithStreamChoice() } returns true
        }
        val account = mockk<AuthManager> { every { authState } returns MutableStateFlow<AuthState>(AuthState.SignedOut) }
        val state = mockk<ProfileSettingsSyncStateStore> { every { accountReads } returns MutableStateFlow(0) }
        val choice = StreamChoiceSettingsDataStore(factory, profiles)
        val rules = tracked(
            StreamRulesRepository(choice, playerSettings(), DebridSettingsDataStore(factory, profiles), device, profiles, account, state, mockk(), mockk()), "scope"
        )
        kotlinx.coroutines.delay(300)
        problem = null
        choice.setStyle(ViewingStyle.HOME_CINEMA)
        assertEquals(ViewingStyle.HOME_CINEMA, soon { rules.rules.first { it.style == ViewingStyle.HOME_CINEMA } }.style)
    }

    @Test
    fun `a reader that is really cancelled stops`() = runBlocking {
        var after = false
        try {
            carryOnUnsaved("test") { throw CancellationException("gone") }
            after = true
        } catch (_: CancellationException) {
        }
        assertFalse(after)
    }
}
