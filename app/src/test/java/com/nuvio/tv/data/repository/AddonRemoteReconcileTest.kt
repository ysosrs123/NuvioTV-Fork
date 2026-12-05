package com.nuvio.tv.data.repository

import android.content.Context
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.sync.AddonSyncService
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.data.remote.api.AddonApi
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicLong

class AddonRemoteReconcileTest {

    private val serverAddon = "https://server.example"
    private val newAddon = "https://new.example"

    @Test
    fun `one pull ending does not clear the flag of another that is still running`() {
        val repository = newRepository(AtomicLong(0), MutableStateFlow(emptyList())).first

        repository.isSyncingFromRemote = true
        repository.isSyncingFromRemote = true
        repository.isSyncingFromRemote = false
        assertTrue(repository.isSyncingFromRemote)

        repository.isSyncingFromRemote = false
        assertFalse(repository.isSyncingFromRemote)
        repository.isSyncingFromRemote = false
        assertFalse(repository.isSyncingFromRemote)
    }

    @Test
    fun `an addon installed a moment ago survives a pull that does not have it yet`() = runBlocking {
        val now = AtomicLong(1_000L)
        val installed = MutableStateFlow(listOf(serverAddon))
        val (repository, preferences) = newRepository(now, installed)

        repository.addAddon(newAddon)
        installed.value = listOf(serverAddon, newAddon)
        now.addAndGet(AddonRepositoryImpl.LOCAL_ADD_GRACE_MS - 1)
        repository.reconcileWithRemoteAddonUrls(listOf(serverAddon), removeMissingLocal = true)

        coVerify(exactly = 0) { preferences.setAddonOrder(any()) }
    }

    @Test
    fun `after the grace a local addon missing on the server is removed`() = runBlocking {
        val now = AtomicLong(1_000L)
        val installed = MutableStateFlow(listOf(serverAddon))
        val (repository, preferences) = newRepository(now, installed)

        repository.addAddon(newAddon)
        installed.value = listOf(serverAddon, newAddon)
        now.addAndGet(AddonRepositoryImpl.LOCAL_ADD_GRACE_MS)
        repository.reconcileWithRemoteAddonUrls(listOf(serverAddon), removeMissingLocal = true)

        coVerify(exactly = 1) { preferences.setAddonOrder(listOf(serverAddon)) }
    }

    private fun newRepository(
        now: AtomicLong,
        installed: MutableStateFlow<List<String>>
    ): Pair<AddonRepositoryImpl, AddonPreferences> {
        val preferences = mockk<AddonPreferences>()
        every { preferences.installedAddonUrls } returns installed
        every { preferences.userSetNames } returns flowOf(emptyMap())
        every { preferences.addonEnabledStates } returns flowOf(emptyMap())
        coEvery { preferences.addAddon(any()) } returns true
        coEvery { preferences.setAddonOrder(any()) } returns true
        val authManager = mockk<AuthManager>(relaxed = true)
        every { authManager.isAuthenticated } returns false
        val repository = AddonRepositoryImpl(
            api = mockk<AddonApi>(relaxed = true),
            preferences = preferences,
            addonSyncService = mockk<AddonSyncService>(relaxed = true),
            authManager = authManager,
            context = mockk<Context>(relaxed = true),
            dispatcher = Dispatchers.IO,
            clock = { now.get() }
        )
        return repository to preferences
    }
}
