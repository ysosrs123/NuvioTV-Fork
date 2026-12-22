package com.nuvio.tv.ui.screens.account

import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.AuthState
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SyncOverviewMemoryTest {
    @get:Rule
    val mainDispatcher = MainDispatcherRule()

    private val overview = SyncOverview(profileCount = 2, totalAddons = 7, totalLibrary = 40)

    @Test
    fun `each account keeps its own overview and sign-out forgets them`() {
        val memory = SyncOverviewMemory()
        memory.put("a", overview)
        memory.put("b", overview.copy(totalAddons = 1))
        assertEquals(7, memory.get("a")!!.totalAddons)
        assertEquals(1, memory.get("b")!!.totalAddons)
        assertNull(memory.get(null))
        memory.clear()
        assertNull(memory.get("a"))
        assertNull(memory.get("b"))
    }

    @Test
    fun `the account page shows the last overview at once and keeps it when the refresh fails`() = runTest {
        val auth = MutableStateFlow<AuthState>(AuthState.FullAccount("a", "a@example.com"))
        val memory = SyncOverviewMemory().apply { put("a", overview) }
        val viewModel = accountViewModel(auth, memory)

        assertEquals(overview, viewModel.uiState.value.syncOverview)
        runCurrent()
        assertEquals(overview, viewModel.uiState.value.syncOverview)
        assertFalse(viewModel.uiState.value.isSyncOverviewLoading)

        auth.value = AuthState.SignedOut
        runCurrent()
        assertNull(viewModel.uiState.value.syncOverview)
        assertNull(memory.get("a"))
    }

    @Test
    fun `another account starts without an overview`() = runTest {
        val auth = MutableStateFlow<AuthState>(AuthState.FullAccount("b", "b@example.com"))
        val memory = SyncOverviewMemory().apply { put("a", overview) }
        assertNull(accountViewModel(auth, memory).uiState.value.syncOverview)
    }

    private fun accountViewModel(auth: MutableStateFlow<AuthState>, memory: SyncOverviewMemory) = AccountViewModel(
        authManager = mockk<AuthManager>(relaxed = true) {
            every { authState } returns auth
            coEvery { getEffectiveUserId(any()) } returns null
        },
        syncRepository = mockk(relaxed = true), pluginSyncService = mockk(relaxed = true),
        addonSyncService = mockk(relaxed = true), watchProgressSyncService = mockk(relaxed = true),
        librarySyncService = mockk(relaxed = true), watchedItemsSyncService = mockk(relaxed = true),
        profileSettingsSyncService = mockk(relaxed = true), providerCredentialSyncService = mockk(relaxed = true),
        pluginManager = mockk(relaxed = true), addonRepository = mockk(relaxed = true),
        watchProgressRepository = mockk(relaxed = true), libraryRepository = mockk(relaxed = true),
        watchProgressPreferences = mockk(relaxed = true), libraryPreferences = mockk(relaxed = true),
        watchedItemsPreferences = mockk(relaxed = true), traktAuthDataStore = mockk(relaxed = true),
        postgrest = mockk(relaxed = true),
        profileManager = mockk<ProfileManager>(relaxed = true) { every { profiles } returns MutableStateFlow(emptyList()) },
        authDiagnosticReportRepository = mockk(relaxed = true), serverConfiguration = mockk(relaxed = true),
        syncOverviewMemory = memory, context = mockk(relaxed = true)
    )
}
