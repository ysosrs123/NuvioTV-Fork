package com.nuvio.tv.core.sync

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.recommendations.TvRecommendationManager
import com.nuvio.tv.core.util.AppUiStarted
import com.nuvio.tv.data.repository.LibraryRepositoryImpl
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.LibrarySourceMode
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The profile list read while Arc is in use, so a profile removed on another device closes without a restart. */
@OptIn(ExperimentalCoroutinesApi::class)
class StartupSyncProfileListTest {
    private val dispatcher = StandardTestDispatcher()
    private val active = MutableStateFlow(5)
    private val deleted = mutableSetOf<Int>()
    private var goneOnAccount = false
    private var listReadable = true
    private var listReads = 0
    private var listTakesMs = 0L
    private var addonsTakeMs = 0L
    private var addonsRunning = false
    private val librariesOf = mutableListOf<Int>()
    private val addonsOf = mutableListOf<Int>()
    private var pinReads = 0
    private val pinMarks = mockk<com.nuvio.tv.core.profile.ProfilePinMarks> {
        coEvery { refresh() } answers { pinReads++; true }
    }
    private val sessions = mutableListOf<PlayerSessionTracker.Session>()
    private val timerScope = PlayerSessionTracker.timerScope
    private val closeHandOff = PlayerSessionTracker.closeHandOff

    @Before
    fun setUp() {
        mockkStatic(Dispatchers::class)
        every { Dispatchers.IO } returns dispatcher
        mockkObject(AppUiStarted)
        every { AppUiStarted.started } returns MutableStateFlow(false)
        PlayerSessionTracker.timerScope = CoroutineScope(dispatcher)
        PlayerSessionTracker.closeHandOff = { it.run() }
        TvRecommendationManager.isPlaybackActive.value = false
    }

    @After
    fun tearDown() {
        sessions.forEach { it.close() }
        TvRecommendationManager.isPlaybackActive.value = false
        PlayerSessionTracker.timerScope = timerScope
        PlayerSessionTracker.closeHandOff = closeHandOff
        unmockkObject(AppUiStarted)
        unmockkStatic(Dispatchers::class)
    }

    private fun play() = PlayerSessionTracker.open().also {
        sessions += it
        it.firstFrame()
        TvRecommendationManager.isPlaybackActive.value = true
    }

    private fun service(
        account: AuthState = AuthState.FullAccount("user-a", "a@example.com"),
        plugins: com.nuvio.tv.core.plugin.PluginManager = mockk(relaxed = true)
    ): StartupSyncService {
        val auth = mockk<AuthManager>(relaxed = true)
        every { auth.authState } returns MutableStateFlow(account)
        val profileManager = mockk<ProfileManager>(relaxed = true)
        every { profileManager.activeProfileReady } returns MutableStateFlow(true)
        every { profileManager.activeProfileId } returns active
        every { profileManager.isProfileDeleted(any()) } answers { firstArg<Int>() in deleted }
        val profiles = mockk<ProfileSyncService>()
        coEvery { profiles.refreshProfiles(any()) } coAnswers {
            val mayApply = firstArg<() -> Boolean>()
            if (!mayApply()) return@coAnswers false
            listReads++
            delay(listTakesMs)
            if (!listReadable || !mayApply()) return@coAnswers false
            assertTrue("the profile changed under a running pull", !(goneOnAccount && addonsRunning))
            if (goneOnAccount) {
                deleted += 5
                active.value = 1
            }
            true
        }
        val settings = mockk<ProfileSettingsSyncService>()
        coEvery { settings.pullCurrentProfileFromRemote() } returns Result.success(true)
        val library = mockk<LibrarySyncService>()
        coEvery { library.syncFromRemote(any()) } coAnswers {
            librariesOf += firstArg<Int>()
            Result.success(LibraryRemoteSyncResult(0, 0, 0, 0, false, false))
        }
        val libraryRepository = mockk<LibraryRepositoryImpl>(relaxed = true)
        every { libraryRepository.sourceMode } returns flowOf(LibrarySourceMode.LOCAL)
        val addons = mockk<AddonSyncService>()
        coEvery { addons.fetchAndApplyRemoteAddonUrls() } coAnswers {
            addonsOf += active.value
            addonsRunning = true
            delay(addonsTakeMs)
            addonsRunning = false
            Result.success(emptyList())
        }
        val homeRows = mockk<HomeCatalogSettingsSyncService>()
        coEvery { homeRows.pullFromRemote() } returns Result.success(true)
        val watchProgress = mockk<WatchProgressSyncService>(relaxed = true)
        coEvery { watchProgress.shouldUseSupabaseWatchProgressSync(any()) } returns false
        return StartupSyncService(
            auth, mockk(relaxed = true), addons, mockk(relaxed = true), homeRows, watchProgress, library,
            mockk(relaxed = true), settings, mockk(relaxed = true), profiles, dagger.Lazy { plugins },
            mockk(relaxed = true), mockk(relaxed = true), libraryRepository, mockk(relaxed = true), profileManager,
            mockk(relaxed = true), mockk(relaxed = true), pinMarks
        )
    }

    @Test
    fun `coming to the front reads the list, and a removed profile is not synced any more`() = runTest(dispatcher) {
        goneOnAccount = true
        service().requestForegroundSync()
        advanceUntilIdle()
        assertEquals(1, active.value)
        assertTrue(librariesOf.isEmpty() && addonsOf.isEmpty())
    }

    @Test
    fun `a profile that is still there syncs as before`() = runTest(dispatcher) {
        service().requestForegroundSync()
        advanceUntilIdle()
        assertEquals(5, active.value)
        assertEquals(listOf(5), librariesOf)
        assertEquals(listOf(5), addonsOf)
    }

    @Test
    fun `the PIN marks are read along with the list, not during a film`() = runTest(dispatcher) {
        val sync = service()
        val film = play()
        advanceTimeBy(2 * 60_000L)
        sync.requestForegroundSync()
        advanceTimeBy(10_000)
        assertEquals(0, pinReads)
        film.close()
        advanceUntilIdle()
        assertTrue(pinReads > 0)
    }

    @Test
    fun `the periodic sync reads the list too`() = runTest(dispatcher) {
        goneOnAccount = true
        val sync = service()
        sync.startPeriodicSurfacePulls()
        advanceTimeBy(15 * 60_000L + 1_000)
        sync.stopPeriodicSurfacePulls()
        advanceUntilIdle()
        assertEquals(1, active.value)
    }

    @Test
    fun `a film plays to its end before the removed profile closes`() = runTest(dispatcher) {
        goneOnAccount = true
        val sync = service()
        val film = play()
        advanceTimeBy(2 * 60_000L)
        sync.startPeriodicSurfacePulls()
        advanceTimeBy(60 * 60_000L)
        sync.stopPeriodicSurfacePulls()
        assertEquals(5, active.value)
        assertEquals(0, listReads)
        assertTrue("nothing is pulled during a film", librariesOf.isEmpty())
        film.close()
        advanceUntilIdle()
        assertEquals(1, active.value)
        assertEquals(1, listReads)
    }

    @Test
    fun `the account is pulled once when a long film ends, and every fifteen minutes from then on`() = runTest(dispatcher) {
        val sync = service()
        sync.startPeriodicSurfacePulls()
        val film = play()
        advanceTimeBy(3 * 60 * 60_000L)
        val during = librariesOf.size
        film.close()
        sync.requestNavigationSync()
        advanceTimeBy(60_000L)
        val after = librariesOf.size
        advanceTimeBy(15 * 60_000L)
        sync.stopPeriodicSurfacePulls()
        assertEquals(listOf(0, 1, 2), listOf(during, after, librariesOf.size))
    }

    @Test
    fun `a film left paused lets the account through, and a removed profile still closes after it`() = runTest(dispatcher) {
        goneOnAccount = true
        val sync = service()
        val film = play()
        sync.startPeriodicSurfacePulls()
        advanceTimeBy(60 * 60_000L)
        TvRecommendationManager.isPlaybackActive.value = false
        advanceTimeBy(14 * 60_000L)
        val shortPause = librariesOf.size
        advanceTimeBy(2 * 60_000L)
        val longPause = librariesOf.size
        advanceTimeBy(8 * 60 * 60_000L)
        sync.stopPeriodicSurfacePulls()
        assertEquals(listOf(0, 1), listOf(shortPause, longPause))
        assertTrue("the account keeps coming through a night", librariesOf.size >= 16)
        assertEquals(5, active.value)
        film.close()
        advanceUntilIdle()
        assertEquals(1, active.value)
    }

    @Test
    fun `a pause that ends in time starts the wait again`() = runTest(dispatcher) {
        val sync = service()
        val film = play()
        sync.requestForegroundSync()
        repeat(4) {
            TvRecommendationManager.isPlaybackActive.value = false
            advanceTimeBy(14 * 60_000L)
            TvRecommendationManager.isPlaybackActive.value = true
            advanceTimeBy(5 * 60_000L)
        }
        assertEquals(emptyList<Int>(), librariesOf)
        film.close()
        advanceUntilIdle()
        assertEquals(listOf(5), librariesOf)
    }

    @Test
    fun `the plug-in repositories are refreshed once, after the film`() = runTest(dispatcher) {
        every { AppUiStarted.started } returns MutableStateFlow(true)
        var refreshes = 0
        val plugins = mockk<com.nuvio.tv.core.plugin.PluginManager>(relaxed = true) {
            coEvery { refreshAllRepositories() } coAnswers { refreshes++; Unit }
        }
        val film = play()
        service(AuthState.SignedOut, plugins)
        advanceTimeBy(3 * 60 * 60_000L)
        assertEquals(0, refreshes)
        film.close()
        advanceTimeBy(60 * 60_000L)
        assertEquals(1, refreshes)
    }

    @Test
    fun `a film started while the list is read is left alone, and the list is read after it`() = runTest(dispatcher) {
        goneOnAccount = true
        listTakesMs = 1_000
        service().requestForegroundSync()
        advanceTimeBy(3_000)
        assertEquals(1, listReads)
        val film = play()
        advanceTimeBy(30 * 60_000L)
        assertEquals(5, active.value)
        film.close()
        advanceUntilIdle()
        assertEquals(1, active.value)
    }

    @Test
    fun `the next episode straight after the last one is not cut off`() = runTest(dispatcher) {
        goneOnAccount = true
        val sync = service()
        val first = play()
        advanceTimeBy(2 * 60_000L)
        sync.requestForegroundSync()
        advanceTimeBy(10_000)
        first.close()
        advanceTimeBy(1_000)
        val second = play()
        advanceTimeBy(20 * 60_000L)
        assertEquals(5, active.value)
        second.close()
        advanceUntilIdle()
        assertEquals(1, active.value)
    }

    @Test
    fun `the list waits while a pull for the active profile runs`() = runTest(dispatcher) {
        addonsTakeMs = 60_000
        val sync = service()
        val film = play()
        advanceTimeBy(2 * 60_000L)
        sync.requestForegroundSync()
        advanceTimeBy(10_000)
        goneOnAccount = true
        film.close()
        advanceTimeBy(20_000)
        assertEquals(5, active.value)
        advanceUntilIdle()
        assertEquals(1, active.value)
    }

    @Test
    fun `a list that cannot be read does not stop the rest`() = runTest(dispatcher) {
        listReadable = false
        service().requestForegroundSync()
        advanceUntilIdle()
        assertEquals(listOf(5), librariesOf)
        assertEquals(listOf(5), addonsOf)
    }
}
