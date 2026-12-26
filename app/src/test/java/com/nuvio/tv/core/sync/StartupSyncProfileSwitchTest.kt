package com.nuvio.tv.core.sync

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.util.AppUiStarted
import com.nuvio.tv.data.local.StartupSyncPreferences
import com.nuvio.tv.data.local.StartupSyncState
import com.nuvio.tv.data.repository.LibraryRepositoryImpl
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.LibrarySourceMode
import com.nuvio.tv.domain.model.UserProfile
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The sync a profile switch asks for, while the active profile's number can still be the old one. */
@OptIn(ExperimentalCoroutinesApi::class)
class StartupSyncProfileSwitchTest {
    private val dispatcher = StandardTestDispatcher()
    private val active = MutableStateFlow(1)
    private val signIns = mutableListOf<Int>()
    private val libraries = mutableListOf<Int>()
    private val settingsReadFor = mutableListOf<Int>()
    private val addonsReadFor = mutableListOf<Int>()
    private val fullPulls = mutableListOf<Int>()
    private var settingsTakeMs = 0L
    private val deleted = mutableSetOf<Int>()
    private var onSignIns: () -> Unit = {}

    @Before
    fun setUp() {
        mockkStatic(Dispatchers::class)
        every { Dispatchers.IO } returns dispatcher
        mockkObject(AppUiStarted)
        every { AppUiStarted.started } returns MutableStateFlow(false)
    }

    @After
    fun tearDown() {
        unmockkObject(AppUiStarted)
        unmockkStatic(Dispatchers::class)
    }

    private fun service(): StartupSyncService {
        val auth = mockk<AuthManager>(relaxed = true)
        every { auth.authState } returns MutableStateFlow(AuthState.FullAccount("user-a", "a@example.com"))
        every { auth.isAuthenticated } returns false
        val profileManager = mockk<ProfileManager>(relaxed = true)
        every { profileManager.activeProfileId } returns active
        every { profileManager.isProfileDeleted(any()) } answers { firstArg<Int>() in deleted }
        val profiles = mockk<ProfileSyncService>()
        coEvery { profiles.pullFromRemote(any()) } returns Result.success(emptyList<UserProfile>())
        val settings = mockk<ProfileSettingsSyncService>()
        coEvery { settings.pullCurrentProfileFromRemote() } coAnswers {
            settingsReadFor += active.value
            delay(settingsTakeMs)
            Result.success(true)
        }
        val credentials = mockk<ProviderCredentialSyncService>()
        coEvery { credentials.syncFromRemote(any()) } coAnswers {
            signIns += firstArg<Int>()
            onSignIns()
            Result.success(true)
        }
        val library = mockk<LibrarySyncService>()
        coEvery { library.syncFromRemote(any()) } coAnswers {
            libraries += firstArg<Int>()
            Result.success(LibraryRemoteSyncResult(0, 0, 0, 0, false, false))
        }
        val libraryRepository = mockk<LibraryRepositoryImpl>(relaxed = true)
        every { libraryRepository.sourceMode } returns flowOf(LibrarySourceMode.LOCAL)
        val addons = mockk<AddonSyncService>()
        coEvery { addons.fetchAndApplyRemoteAddonUrls() } coAnswers {
            addonsReadFor += active.value
            Result.success(emptyList())
        }
        val collections = mockk<CollectionSyncService>()
        coEvery { collections.pullFromRemote() } returns Result.success(true)
        val homeRows = mockk<HomeCatalogSettingsSyncService>()
        coEvery { homeRows.pullFromRemote() } returns Result.success(true)
        val watchProgress = mockk<WatchProgressSyncService>(relaxed = true)
        coEvery { watchProgress.shouldUseSupabaseWatchProgressSync(any()) } returns false
        val saved = mockk<StartupSyncPreferences>()
        coEvery { saved.getState(any()) } returns StartupSyncState(null, 0L, false)
        coEvery { saved.markFullPull(any(), any(), any()) } coAnswers { fullPulls += firstArg<Int>() }
        return StartupSyncService(
            auth, mockk(relaxed = true), addons, collections, homeRows, watchProgress, library, mockk(relaxed = true),
            settings, credentials, profiles, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            libraryRepository, mockk(relaxed = true), profileManager, saved, mockk(relaxed = true),
            mockk(relaxed = true)
        )
    }

    private fun forget() = listOf(signIns, libraries, settingsReadFor, addonsReadFor, fullPulls).forEach { it.clear() }

    private fun assertOnlySynced(profileId: Int) {
        listOf(signIns, libraries, settingsReadFor, addonsReadFor, fullPulls)
            .forEach { assertEquals(listOf(profileId), it) }
    }

    @Test
    fun `a switch syncs the chosen profile, not the one just left`() = runTest(dispatcher) {
        val sync = service()
        sync.requestSyncNow(profileId = 5)
        runCurrent()
        active.value = 5
        advanceUntilIdle()
        assertOnlySynced(5)
    }

    @Test
    fun `the chosen profile is synced although the one just left was synced seconds ago`() = runTest(dispatcher) {
        val sync = service()
        sync.requestSyncNow(profileId = 1)
        advanceUntilIdle()
        assertOnlySynced(1)
        forget()

        sync.requestSyncNow(profileId = 5)
        runCurrent()
        active.value = 5
        advanceUntilIdle()
        assertOnlySynced(5)
    }

    @Test
    fun `a switch while the old profile still syncs is followed by a sync of the chosen one`() = runTest(dispatcher) {
        settingsTakeMs = 1_000
        val sync = service()
        sync.requestSyncNow(profileId = 1)
        advanceTimeBy(500)
        active.value = 5
        sync.requestSyncNow(profileId = 5)
        advanceUntilIdle()
        assertEquals(listOf(1, 5), settingsReadFor)
        assertEquals(listOf(5), addonsReadFor)
        assertEquals(listOf(5), libraries)
        assertEquals(listOf(5), fullPulls)
    }

    @Test
    fun `there and back during a sync leaves the first profile fully synced`() = runTest(dispatcher) {
        settingsTakeMs = 1_000
        val sync = service()
        sync.requestSyncNow(profileId = 1)
        advanceTimeBy(300)
        active.value = 5
        sync.requestSyncNow(profileId = 5)
        advanceTimeBy(300)
        active.value = 1
        sync.requestSyncNow(profileId = 1)
        advanceUntilIdle()
        assertFalse(5 in fullPulls)
        assertEquals(listOf(1), fullPulls)
        assertEquals(1, addonsReadFor.last())
    }

    @Test
    fun `picking the profile that already syncs does not sync it twice`() = runTest(dispatcher) {
        settingsTakeMs = 1_000
        val sync = service()
        sync.requestSyncNow(profileId = 1)
        advanceTimeBy(500)
        sync.requestSyncNow(profileId = 1)
        advanceUntilIdle()
        assertOnlySynced(1)
    }

    @Test
    fun `a number that stays the old one never makes the old profile's settings count as the new one's`() = runTest(dispatcher) {
        val sync = service()
        sync.requestSyncNow(profileId = 5)
        advanceUntilIdle()
        assertTrue(signIns.isNotEmpty() && signIns.all { it == 5 })
        assertTrue(settingsReadFor.isEmpty() && addonsReadFor.isEmpty() && libraries.isEmpty())
        assertTrue(fullPulls.isEmpty())

        active.value = 5
        forget()
        sync.requestSyncNow(profileId = 5)
        advanceUntilIdle()
        assertOnlySynced(5)
    }

    @Test
    fun `a profile that goes away during its sync is followed by the one that became active`() = runTest(dispatcher) {
        active.value = 5
        settingsTakeMs = 1_000
        val sync = service()
        sync.requestSyncNow(profileId = 5)
        advanceTimeBy(500)
        active.value = 1
        advanceUntilIdle()
        assertEquals(listOf(1), addonsReadFor)
        assertEquals(listOf(1), fullPulls)
    }

    @Test
    fun `settings left out before the number arrived are read before the sync counts as done`() = runTest(dispatcher) {
        onSignIns = { active.value = 5 }
        val sync = service()
        sync.requestSyncNow(profileId = 5)
        advanceUntilIdle()
        assertEquals(listOf(5), settingsReadFor)
        assertEquals(listOf(5), fullPulls)
        assertEquals(listOf(5, 5), signIns)
    }

    @Test
    fun `a chosen profile that is gone is not synced, the active one is`() = runTest(dispatcher) {
        deleted += 5
        val sync = service()
        sync.requestSyncNow(profileId = 5)
        advanceUntilIdle()
        assertOnlySynced(1)
        assertEquals(0L, testScheduler.currentTime)
    }
}
