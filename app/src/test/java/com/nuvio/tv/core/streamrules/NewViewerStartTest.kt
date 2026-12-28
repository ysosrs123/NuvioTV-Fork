package com.nuvio.tv.core.streamrules

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.TestPreferencesStore
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.ProfileSettingsSyncStateStore
import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.local.PlayerSettingsUpkeep
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.local.StreamChoiceSettingsDataStore
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.DebridSettings
import com.nuvio.tv.domain.model.DebridStreamPreferences
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.retry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private val STYLE = StreamChoiceSettingsDataStore.styleKey
private val AUDIO = stringPreferencesKey("preferred_audio_language")
private val UPKEEP_DONE = booleanPreferencesKey("migration_vod_cache_back_buffer_zeroed_done")
private val SIGNED_IN = AuthState.FullAccount("user-a", "a@example.com")

/** A box with Arc's own stores and upkeep on the settings files [open] gives it. */
private class Box(private val open: (String) -> DataStore<Preferences>) {
    private val stores = ConcurrentHashMap<String, DataStore<Preferences>>()
    private val scopes = mutableListOf<CoroutineScope>()
    private val factory = mockk<ProfileDataStoreFactory> {
        every { get(any(), any()) } answers { stores.computeIfAbsent("${secondArg<String>()}_${firstArg<Int>()}", open) }
    }
    private val profiles = mockk<ProfileManager> { every { activeProfileId } returns MutableStateFlow(1) }
    private var installedNew = true
    // Made before a test replaces Dispatchers: coEvery reads Dispatchers.Default while it records.
    private val device = mockk<DeviceFactsSource> {
        every { facts } returns MutableStateFlow(null)
        coEvery { installedWithStreamChoice() } answers { installedNew }
    }
    val auth = MutableStateFlow<AuthState>(AuthState.SignedOut)
    val reads = MutableStateFlow(0)
    var readFor: String? = null

    fun player(profileId: Int = 1) = factory.get(profileId, "player_settings")
    fun choice() = factory.get(1, StreamChoiceSettingsDataStore.FEATURE)
    fun choiceStore() = StreamChoiceSettingsDataStore(factory, profiles)
    fun debridStore() = DebridSettingsDataStore(factory, profiles)
    fun playerSettings() = PlayerSettingsDataStore(factory, profiles, mockk(relaxed = true)).also { track(it, "ioScope") }

    fun start(newInstall: Boolean = true, rules: DebridStreamPreferences = DebridStreamPreferences()): PlayerSettingsDataStore {
        val settings = playerSettings()
        val debrid = mockk<DebridSettingsDataStore> { every { this@mockk.settings } returns flowOf(DebridSettings(streamPreferences = rules)) }
        installedNew = newInstall
        val account = mockk<AuthManager> {
            every { authState } returns auth
            every { currentUserId } answers { (auth.value as? AuthState.FullAccount)?.userId }
        }
        val state = mockk<ProfileSettingsSyncStateStore> {
            every { accountReads } returns reads
            every { accountRead(any(), any()) } answers { readFor == secondArg<String>() }
        }
        track(StreamRulesRepository(choiceStore(), settings, debrid, device, profiles, account, state, mockk(), mockk()), "scope")
        return settings
    }

    fun close() = scopes.forEach { it.cancel() }

    private fun track(owner: Any, field: String) {
        scopes += owner.javaClass.getDeclaredField(field).apply { isAccessible = true }.get(owner) as CoroutineScope
    }
}

/** Where a viewer who is new to Arc starts. */
@OptIn(ExperimentalCoroutinesApi::class)
class NewViewerStartTest {
    private val dispatcher = StandardTestDispatcher()
    private var refusedStyleWrites = 0
    private val box = Box { name ->
        val store = TestPreferencesStore()
        if (!name.startsWith(StreamChoiceSettingsDataStore.FEATURE)) store else object : DataStore<Preferences> by store {
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
                if (refusedStyleWrites-- > 0) throw IOException("No space left on device")
                return store.updateData(transform)
            }
        }
    }

    @Before
    fun setUp() {
        mockkStatic(Dispatchers::class)
        every { Dispatchers.IO } returns dispatcher
        every { Dispatchers.Default } returns dispatcher
    }

    @After
    fun tearDown() {
        box.close()
        unmockkStatic(Dispatchers::class)
    }

    @Test
    fun `a new profile still counts as new after Arc's own upkeep`() = runTest(dispatcher) {
        val settings = box.playerSettings()
        runCurrent()
        assertTrue(settings.isNewProfile(1))
    }

    @Test
    fun `the upkeep writes nothing on an empty profile that is not listed`() = runTest(dispatcher) {
        box.playerSettings()
        runCurrent()
        assertEquals(PlayerSettingsUpkeep.values, player().asMap().mapKeys { it.key.name })
    }

    @Test
    fun `a value the viewer or an older Arc saved makes a profile an existing one`() = runTest(dispatcher) {
        box.player().edit { it[booleanPreferencesKey("migration_vod_cache_split_done")] = true }
        val settings = box.playerSettings()
        runCurrent()
        assertFalse(settings.isNewProfile(1))

        box.player(2).edit { it[intPreferencesKey("max_buffer_ms")] = 90_000 }
        assertFalse(settings.isNewProfile(2))

        assertTrue(settings.isNewProfile(3))
        box.player(3).edit { it[intPreferencesKey("max_buffer_ms")] = 90_000 }
        assertFalse(settings.isNewProfile(3))
    }

    @Test
    fun `a new viewer without an account starts on Recommended with original audio first`() = runTest(dispatcher) {
        box.start()
        runCurrent()
        assertEquals(ViewingStyle.RECOMMENDED.name, choice()[STYLE])
        assertEquals(true, choice()[StreamChoiceSettingsDataStore.startedByArcKey])
        assertEquals("original", player()[AUDIO])
    }

    @Test
    fun `a start whose last write fails is finished the next time`() = runTest(dispatcher) {
        refusedStyleWrites = 1
        val settings = box.start()
        runCurrent()
        assertNull(choice()[STYLE])
        assertEquals("original", player()[AUDIO])
        assertTrue(settings.isNewProfile(1))

        box.reads.value++
        runCurrent()
        assertEquals(ViewingStyle.RECOMMENDED.name, choice()[STYLE])
    }

    @Test
    fun `an audio language the viewer picks makes a profile an existing one`() = runTest(dispatcher) {
        val settings = box.playerSettings()
        runCurrent()
        settings.seedOriginalAudioFirst(1, "de")
        assertTrue(settings.isNewProfile(1))
        box.player().edit { it[AUDIO] = "fr" }
        assertFalse(settings.isNewProfile(1))
    }

    @Test
    fun `signed in, nothing is decided until the account was read`() = runTest(dispatcher) {
        box.auth.value = AuthState.Loading
        box.start()
        runCurrent()
        assertNull(choice()[STYLE])

        box.auth.value = SIGNED_IN
        runCurrent()
        assertNull(choice()[STYLE])
        assertNull(player()[AUDIO])

        box.readFor = "user-a"
        box.reads.value++
        runCurrent()
        assertEquals(ViewingStyle.RECOMMENDED.name, choice()[STYLE])
    }

    @Test
    fun `a profile the account has settings for keeps today's style`() = runTest(dispatcher) {
        box.auth.value = SIGNED_IN
        val settings = box.start()
        runCurrent()
        box.player().edit { it[PlayerSettingsUpkeep.newHereKey] = false }
        box.readFor = "user-a"
        box.reads.value++
        runCurrent()

        assertFalse(settings.isNewProfile(1))
        assertNull(choice()[STYLE])
    }

    @Test
    fun `an existing profile and an updated box keep today's style`() = runTest(dispatcher) {
        box.player().edit { it[booleanPreferencesKey("migration_vod_cache_split_done")] = true }
        box.start()
        runCurrent()
        assertNull(choice()[STYLE])
    }

    @Test
    fun `a box that was updated never starts a profile on Recommended`() = runTest(dispatcher) {
        box.start(newInstall = false)
        runCurrent()
        assertNull(choice()[STYLE])
    }

    @Test
    fun `a viewer who made Quality rules stays on them`() = runTest(dispatcher) {
        box.start(rules = DebridStreamPreferences(maxResults = 5))
        runCurrent()
        assertNull(choice()[STYLE])
    }

    @Test
    fun `the style the viewer picks is no longer Arc's start`() = runTest(dispatcher) {
        box.start()
        runCurrent()
        box.choiceStore().setStyle(ViewingStyle.RECOMMENDED)
        box.choice().edit { StreamChoiceSettingsDataStore.takeBackStart(it) }
        assertEquals(ViewingStyle.RECOMMENDED.name, choice()[STYLE])
    }

    @Test
    fun `an empty Quality rules store reads as nothing chosen`() = runTest(dispatcher) {
        assertEquals(DebridStreamPreferences(), box.debridStore().settings.first().streamPreferences)
    }

    private suspend fun player() = box.player().data.first()
    private suspend fun choice() = box.choice().data.first()
}

/** The same start with real settings files and Arc's own threads. */
class NewViewerStartFilesTest {
    @get:Rule val folder = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val box = Box { name -> Retrying(PreferenceDataStoreFactory.create(scope = scope) { File(folder.root, "$name.preferences_pb") }) }

    @After
    fun tearDown() {
        box.close()
        scope.cancel()
    }

    @Test
    fun `a new viewer gets the style and the audio`() = runBlocking<Unit> {
        box.start()
        // Asked again each time: one long read can miss a write that starts together with it (b/431787506).
        withTimeout(15_000) {
            while (box.choice().data.first()[STYLE] != ViewingStyle.RECOMMENDED.name) delay(20)
        }
        val player = box.player().data.first()
        assertEquals("original", player[AUDIO])
        assertEquals(true, player[UPKEEP_DONE])
    }

    /** Windows refuses to replace a settings file while another thread reads it. Android doesn't. */
    private class Retrying(private val real: DataStore<Preferences>) : DataStore<Preferences> {
        override val data = real.data.retry(50) { e -> (e is IOException).also { if (it) delay(10) } }

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            repeat(50) {
                try {
                    return real.updateData(transform)
                } catch (_: IOException) {
                    delay(10)
                }
            }
            return real.updateData(transform)
        }
    }
}
