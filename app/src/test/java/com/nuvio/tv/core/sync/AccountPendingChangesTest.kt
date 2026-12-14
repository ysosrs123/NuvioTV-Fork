package com.nuvio.tv.core.sync

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.CollectionsDataStore
import com.nuvio.tv.domain.model.AuthState
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.result.PostgrestResult
import io.github.jan.supabase.serializer.KotlinXSerializer
import io.ktor.http.Headers
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountPendingChangesTest {

    private val preferences = MemoryPreferences()
    private val context = mockk<Context> { every { getSharedPreferences(any(), any()) } returns preferences }
    private val store = AccountPendingChanges(context)

    @Test
    fun `a change belongs to the signed in account, the last one while restoring, nobody once signed out`() {
        assertEquals("a", accountEditOwner(AuthState.FullAccount("a", "a@example.com"), "b"))
        assertEquals("b", accountEditOwner(AuthState.Loading, "b"))
        assertNull(accountEditOwner(AuthState.Loading, null))
        assertNull(accountEditOwner(AuthState.SignedOut, "b"))
    }

    @Test
    fun `only the account a change was made under sends it instead of taking the account copy`() {
        val pending = AccountPendingChange("a", 1)
        assertTrue(pushLocalInsteadOfRemote(pending, "a"))
        assertFalse(pushLocalInsteadOfRemote(pending, "b"))
        assertFalse(pushLocalInsteadOfRemote(pending, null))
        assertFalse(pushLocalInsteadOfRemote(null, "a"))
    }

    @Test
    fun `a mark is cleared by its own push and kept by a later change`() {
        store.mark(AccountSurface.COLLECTIONS, 1, "a")
        val sent = store.sequence(AccountSurface.COLLECTIONS, 1)
        store.mark(AccountSurface.COLLECTIONS, 1, "a")
        store.clear(AccountSurface.COLLECTIONS, 1, sent)
        assertEquals("a", store.pending(AccountSurface.COLLECTIONS, 1)?.ownerUserId)
        store.clear(AccountSurface.COLLECTIONS, 1, store.sequence(AccountSurface.COLLECTIONS, 1))
        assertNull(store.pending(AccountSurface.COLLECTIONS, 1))
    }

    @Test
    fun `marks are kept apart by surface and profile, and a change with no account marks nothing`() {
        store.mark(AccountSurface.ADDONS, 1, "a")
        store.mark(AccountSurface.HOME_LAYOUT, null, null)
        assertTrue(store.hasPending(AccountSurface.ADDONS, 1))
        assertFalse(store.hasPending(AccountSurface.ADDONS, 2))
        assertFalse(store.hasPending(AccountSurface.COLLECTIONS, 1))
        assertFalse(store.hasPending(AccountSurface.HOME_LAYOUT))
    }

    @Test
    fun `signing out with the data cleared drops every mark and the last account`() {
        store.lastAccount = "a"
        store.mark(AccountSurface.PLUGINS, 1, "a")
        AccountPendingChanges.clearAll(context)
        assertNull(store.lastAccount)
        assertFalse(store.hasPending(AccountSurface.PLUGINS, 1))
    }

    @Test
    fun `collections changed while the sign-in was restoring are sent at the next pull, not replaced`() = runBlocking {
        val authState = MutableStateFlow<AuthState>(AuthState.Loading)
        store.lastAccount = "a"
        val harness = collections(authState)

        harness.service.triggerPush()
        authState.value = AuthState.FullAccount("a", "a@example.com")
        harness.service.pullFromRemote()

        assertEquals(listOf("sync_push_collections"), harness.calls)
        coVerify(exactly = 0) { harness.data.setCollections(any()) }
        assertFalse(store.hasPending(AccountSurface.COLLECTIONS, 1))
    }

    @Test
    fun `another account's unsent collections do not stop this account's copy arriving`() = runBlocking {
        val authState = MutableStateFlow<AuthState>(AuthState.Loading)
        store.lastAccount = "a"
        val harness = collections(authState)

        harness.service.triggerPush()
        authState.value = AuthState.FullAccount("b", "b@example.com")
        harness.service.pullFromRemote()

        assertEquals(listOf("sync_pull_collections"), harness.calls)
        coVerify(exactly = 1) { harness.data.setCollections(any()) }
        assertTrue(store.hasPending(AccountSurface.COLLECTIONS, 1))
    }

    @Test
    fun `a failed push keeps its mark for the next pull`() = runBlocking {
        val authState = MutableStateFlow<AuthState>(AuthState.FullAccount("a", "a@example.com"))
        val harness = collections(authState, pushFails = true)

        harness.service.triggerPush()
        kotlinx.coroutines.delay(800)

        assertEquals(listOf("sync_push_collections"), harness.calls)
        assertTrue(store.hasPending(AccountSurface.COLLECTIONS, 1))
    }

    @Test
    fun `an empty key set is pushed only for a change marked on this box`() {
        assertTrue(shouldPushProviderKeys(changedHere = true, unsentThisSession = false, localEmpty = true))
        assertTrue(shouldPushProviderKeys(changedHere = false, unsentThisSession = true, localEmpty = false))
        assertFalse(shouldPushProviderKeys(changedHere = false, unsentThisSession = true, localEmpty = true))
        assertFalse(shouldPushProviderKeys(changedHere = false, unsentThisSession = false, localEmpty = false))
    }

    @Test
    fun `marked add-ons are sent and the box's list comes back for the reconcile`() = runBlocking {
        store.mark(AccountSurface.ADDONS, 1, "a")
        val harness = addons(usesPrimary = false)

        val urls = harness.service.fetchAndApplyRemoteAddonUrls().getOrNull()

        assertEquals(listOf("https://local.example/manifest.json"), urls)
        assertEquals(listOf("sync_push_addons"), harness.calls)
        assertFalse(store.hasPending(AccountSurface.ADDONS, 1))
    }

    @Test
    fun `a profile that uses the primary's add-ons drops its mark and sends nothing`() = runBlocking {
        store.mark(AccountSurface.ADDONS, 2, "a")
        val harness = addons(usesPrimary = true)

        harness.service.markLocalChange()
        harness.service.fetchAndApplyRemoteAddonUrls()

        assertTrue(harness.calls.isEmpty())
        assertFalse(store.hasPending(AccountSurface.ADDONS, 2))
    }

    @Test
    fun `a marked Home layout is sent instead of the account's being applied`() = runBlocking {
        store.mark(AccountSurface.HOME_LAYOUT, 1, "a")
        val auth = signedIn("a")
        val profiles = mockk<ProfileManager>(relaxed = true)
        every { profiles.activeProfileId } returns MutableStateFlow(1)
        val layout = mockk<com.nuvio.tv.data.local.LayoutPreferenceDataStore>(relaxed = true)
        coEvery { layout.getHomeCatalogSettingsState() } returns LocalHomeCatalogSettingsState()
        coEvery { layout.exportCatalogSettingsToSyncPayload(any(), any()) } returns SyncHomeCatalogPayload()
        val addonRepository = mockk<com.nuvio.tv.domain.repository.AddonRepository>(relaxed = true)
        every { addonRepository.getInstalledAddons() } returns kotlinx.coroutines.flow.flowOf(emptyList())
        val (postgrest, calls) = recordingPostgrest(
            "sync_pull_home_catalog_settings" to "[]"
        )
        val service = HomeCatalogSettingsSyncService(
            postgrest, auth, layout, profiles, addonRepository, mockk(relaxed = true), identity(), store
        )

        service.pullFromRemote()

        assertEquals(listOf("sync_pull_home_catalog_settings", "sync_push_home_catalog_settings"), calls)
        coVerify(exactly = 0) { layout.applyCatalogSettingsFromRemote(any()) }
        assertFalse(store.hasPending(AccountSurface.HOME_LAYOUT, 1))
    }

    private class Addons(val service: AddonSyncService, val calls: List<String>)

    private fun addons(usesPrimary: Boolean): Addons {
        val profileId = if (usesPrimary) 2 else 1
        val profiles = mockk<ProfileManager>(relaxed = true)
        every { profiles.activeProfileId } returns MutableStateFlow(profileId)
        every { profiles.activeProfile } returns com.nuvio.tv.domain.model.UserProfile(
            profileId, "P", "#000000", usesPrimaryAddons = usesPrimary
        )
        val preferences = mockk<com.nuvio.tv.data.local.AddonPreferences>(relaxed = true)
        every { preferences.installedAddonUrls } returns kotlinx.coroutines.flow.flowOf(listOf("https://local.example/manifest.json"))
        every { preferences.userSetNames } returns kotlinx.coroutines.flow.flowOf(emptyMap())
        every { preferences.addonEnabledStates } returns kotlinx.coroutines.flow.flowOf(emptyMap())
        val (postgrest, calls) = recordingPostgrest()
        every { postgrest.from(any<String>()) } throws IllegalStateException("no remote table in this test")
        return Addons(AddonSyncService(postgrest, signedIn("a"), preferences, profiles, identity(), store), calls)
    }

    private fun signedIn(userId: String): AuthManager {
        val auth = mockk<AuthManager>(relaxed = true)
        val state = AuthState.FullAccount(userId, "$userId@example.com")
        every { auth.authState } returns MutableStateFlow(state)
        every { auth.isAuthenticated } returns true
        every { auth.currentUserId } returns userId
        coEvery { auth.getEffectiveUserId(any()) } returns userId
        return auth
    }

    private fun identity() = mockk<SyncClientIdentity> { every { currentClientId() } returns "test" }

    private fun recordingPostgrest(vararg answers: Pair<String, String>): Pair<Postgrest, MutableList<String>> {
        val calls = mutableListOf<String>()
        val postgrest = mockk<Postgrest>()
        every { postgrest.serializer } returns KotlinXSerializer()
        coEvery { postgrest.rpc(any(), any<JsonObject>()) } answers {
            calls += firstArg<String>()
            PostgrestResult(answers.toMap()[firstArg<String>()] ?: "", Headers.Empty, postgrest)
        }
        return postgrest to calls
    }

    private class Collections(val service: CollectionSyncService, val data: CollectionsDataStore, val calls: List<String>)

    private fun collections(authState: MutableStateFlow<AuthState>, pushFails: Boolean = false): Collections {
        val auth = mockk<AuthManager>(relaxed = true)
        every { auth.authState } returns authState
        every { auth.isAuthenticated } answers { authState.value is AuthState.FullAccount }
        every { auth.currentUserId } answers { (authState.value as? AuthState.FullAccount)?.userId }
        val profiles = mockk<ProfileManager> { every { activeProfileId } returns MutableStateFlow(1) }
        val data = mockk<CollectionsDataStore>(relaxed = true)
        coEvery { data.exportCurrentProfileJson() } returns "[{\"id\":\"local\"}]"
        every { data.importFromJson(any()) } returns listOf(mockk(relaxed = true))
        coEvery { data.getCurrentCollections() } returns listOf(mockk(relaxed = true))
        val calls = mutableListOf<String>()
        val postgrest = mockk<Postgrest>()
        every { postgrest.serializer } returns KotlinXSerializer()
        coEvery { postgrest.rpc(any(), any<JsonObject>()) } answers {
            calls += firstArg<String>()
            if (pushFails && firstArg<String>() == "sync_push_collections") error("Network unavailable")
            val body = if (firstArg<String>() == "sync_pull_collections") {
                "[{\"profile_id\":1,\"collections_json\":[{\"id\":\"remote\"}]}]"
            } else {
                ""
            }
            PostgrestResult(body, Headers.Empty, postgrest)
        }
        val identity = mockk<SyncClientIdentity> { every { currentClientId() } returns "test" }
        return Collections(CollectionSyncService(postgrest, auth, data, profiles, identity, store), data, calls)
    }

    private class MemoryPreferences : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            @Suppress("UNCHECKED_CAST") (values[key] as? MutableSet<String>) ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = key in values
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val changes = mutableMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clear = false

            override fun putString(key: String, value: String?) = apply { changes[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = apply { changes[key] = values }
            override fun putInt(key: String, value: Int) = apply { changes[key] = value }
            override fun putLong(key: String, value: Long) = apply { changes[key] = value }
            override fun putFloat(key: String, value: Float) = apply { changes[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { changes[key] = value }
            override fun remove(key: String) = apply { removals += key }
            override fun clear() = apply { clear = true }
            override fun commit(): Boolean {
                if (clear) values.clear()
                removals.forEach { values.remove(it) }
                values.putAll(changes)
                return true
            }
            override fun apply() {
                commit()
            }
        }
    }
}
