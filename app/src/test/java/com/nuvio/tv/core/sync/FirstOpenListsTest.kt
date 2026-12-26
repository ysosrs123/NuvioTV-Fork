package com.nuvio.tv.core.sync

import android.content.Context
import com.nuvio.tv.TestPreferencesStore
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.data.local.AnimeSkipSettingsDataStore
import com.nuvio.tv.data.local.CollectionsDataStore
import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.MDBListSettingsDataStore
import com.nuvio.tv.data.local.PluginDataStore
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.data.remote.supabase.SupabaseAddon
import com.nuvio.tv.data.remote.supabase.SupabasePlugin
import com.nuvio.tv.data.repository.AddonRepositoryImpl
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.Collection
import com.nuvio.tv.domain.model.PluginRepository
import com.nuvio.tv.domain.model.UserProfile
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.result.PostgrestResult
import io.github.jan.supabase.serializer.KotlinXSerializer
import io.ktor.http.Headers
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val META = "https://v3-cinemeta.strem.io"
private const val SUBS = "https://opensubtitles-v3.strem.io"
private const val A = "https://a.test"
private const val B = "https://b.test"
private const val NEW = "https://new.test"

/** The account as the server keeps it: add-ons and sources missing from a push are deleted, keys are written one by one. */
private class Account {
    var addons = emptyList<SupabaseAddon>()
    var plugins = emptyList<SupabasePlugin>()
    var collections: String? = null
    var home: String? = null
    val keys = LinkedHashMap<String, String>()
    var offline = false
    val calls = mutableListOf<String>()

    fun addon(url: String, order: Int, enabled: Boolean = true, name: String? = null) =
        SupabaseAddon(userId = "a", url = url, sortOrder = order, enabled = enabled, name = name)

    fun plugin(url: String, order: Int) =
        SupabasePlugin(userId = "a", url = url, sortOrder = order, name = "from account", repoType = "NUVIO_JS")

    fun <T> online(answer: () -> T): T = if (offline) throw IOException("offline") else answer()

    val urls get() = addons.sortedBy { it.sortOrder }.map { it.url }
    val sources get() = plugins.sortedBy { it.sortOrder }.map { it.url }

    val rpc = mockk<Postgrest>().also { rpc ->
        every { rpc.serializer } returns KotlinXSerializer()
        coEvery { rpc.rpc(any(), any<JsonObject>()) } answers {
            val name = firstArg<String>()
            val sent = secondArg<JsonObject>()
            calls += name
            online { PostgrestResult(answer(name, sent), Headers.Empty, rpc) }
        }
    }

    private fun JsonObject.text(key: String) = get(key)?.takeIf { it !is JsonNull }?.jsonPrimitive?.contentOrNull

    private fun answer(name: String, sent: JsonObject): String {
        when (name) {
            "sync_push_addons" -> addons = sent.getValue("p_addons").jsonArray.map { it.jsonObject }.map {
                addon(it.text("url")!!, it.getValue("sort_order").jsonPrimitive.int, it.getValue("enabled").jsonPrimitive.boolean, it.text("name"))
            }
            "sync_push_plugins" -> plugins = sent.getValue("p_plugins").jsonArray.map { it.jsonObject }.map {
                plugin(it.text("url")!!, it.getValue("sort_order").jsonPrimitive.int).copy(name = it.text("name"), repoType = it.text("repo_type"))
            }
            "sync_push_collections" -> collections = sent.getValue("p_collections_json").toString()
            "sync_pull_collections" -> return collections?.let { """[{"profile_id":1,"collections_json":$it}]""" } ?: "[]"
            "sync_push_home_catalog_settings" -> home = sent.getValue("p_settings_json").toString()
            "sync_pull_home_catalog_settings" -> return home?.let { """[{"profile_id":1,"settings_json":$it}]""" } ?: "[]"
            "sync_push_provider_credentials" -> entries(sent).forEach { (service, key) -> keys[service] = key }
            "sync_seed_provider_credentials" -> entries(sent).forEach { (service, key) -> keys.putIfAbsent(service, key) }
            "sync_pull_provider_credentials" -> return keys.entries.joinToString(",", "[", "]") { (service, key) ->
                """{"provider":"$service","credential_json":{"${if (service == "animeskip") "client_id" else "api_key"}":"$key"}}"""
            }
        }
        return ""
    }

    private fun entries(sent: JsonObject) = sent.getValue("p_credentials").jsonArray.map { it.jsonObject }.associate {
        it.text("provider")!! to it.getValue("credential_json").jsonObject.values.single().jsonPrimitive.content
    }
}

/** A box that has just opened this profile for the first time. */
class FirstOpenListsTest {
    private val account = Account()
    private val scopes = mutableListOf<CoroutineScope>()
    private val saved = AccountPendingChangesTest.MemoryPreferences()
    private val marks = AccountPendingChanges(mockk<Context> { every { getSharedPreferences(any(), any()) } returns saved })
    private val authState = MutableStateFlow<AuthState>(AuthState.FullAccount("a", "a@example.invalid"))
    private val auth = mockk<AuthManager>(relaxed = true).also { auth ->
        every { auth.authState } returns authState
        every { auth.isAuthenticated } answers { authState.value is AuthState.FullAccount }
        every { auth.currentUserId } answers { (authState.value as? AuthState.FullAccount)?.userId }
        coEvery { auth.getEffectiveUserId(any()) } answers { (authState.value as? AuthState.FullAccount)?.userId }
        coEvery { auth.refreshSessionIfJwtExpired(any()) } returns false
    }
    private val main = UserProfile(1, "Main", "#000000")
    private val second = UserProfile(2, "Second", "#000000")
    private val active = MutableStateFlow(1)
    private val profiles = mockk<ProfileManager>(relaxed = true).also {
        every { it.activeProfileId } returns active
        every { it.activeProfile } answers { if (active.value == 2) second else main }
        every { it.profiles } returns MutableStateFlow(listOf(main, second))
    }
    private val identity = mockk<SyncClientIdentity> { every { currentClientId() } returns "test" }
    private val files = ConcurrentHashMap<String, TestPreferencesStore>()
    private val factory = mockk<ProfileDataStoreFactory>().also {
        every { it.get(any(), any()) } answers { files.computeIfAbsent("${secondArg<String>()}_${firstArg<Int>()}") { TestPreferencesStore() } }
    }

    private val addonStore = AddonPreferences(factory, profiles)
    private val addonSync = AddonSyncService(account.rpc, auth, addonStore, profiles, identity, marks).also {
        it.accountAddons = { _, _ -> account.online { account.addons } }
    }
    private val addons = AddonRepositoryImpl(
        api = mockk<com.nuvio.tv.data.remote.api.AddonApi>(relaxed = true), preferences = addonStore, addonSyncService = addonSync, authManager = auth,
        context = mockk<Context>(relaxed = true), dispatcher = Dispatchers.IO, clock = System::currentTimeMillis
    ).also { track(it, "syncScope") }

    private fun track(owner: Any, field: String) {
        scopes += owner.javaClass.getDeclaredField(field).apply { isAccessible = true }.get(owner) as CoroutineScope
    }

    @After
    fun tearDown() = scopes.forEach { it.cancel() }

    private fun test(block: suspend () -> Unit) = runBlocking<Unit> { withTimeout(30_000) { block() } }

    private suspend fun pullAddons() = runCatching {
        addons.isSyncingFromRemote = true
        try {
            addons.reconcileWithRemoteAddonUrls(addonSync.fetchAndApplyRemoteAddonUrls().getOrThrow(), removeMissingLocal = true)
        } finally {
            addons.isSyncingFromRemote = false
        }
    }

    private suspend fun here() = addonStore.installedAddonUrls.first()

    private fun threeAddons() {
        account.addons = listOf(account.addon(B, 0, name = "Mine"), account.addon(META, 1), account.addon(A, 2, enabled = false))
    }

    // Add-ons

    @Test
    fun `an add-on added before the first read joins the account's list`() = test {
        threeAddons()
        addons.addAddon(NEW)
        addonSync.pushToRemote().getOrThrow()
        assertEquals(listOf(B, META, A, NEW), account.urls)
        pullAddons().getOrThrow()
        assertEquals(listOf(B, META, A, NEW), here())
        assertEquals("Mine", account.addons.first { it.url == B }.name)
        assertFalse(account.addons.first { it.url == A }.enabled)
        assertFalse("a starting add-on the viewer had removed came back", SUBS in account.urls)
        assertFalse(marks.hasPending(AccountSurface.ADDONS, 1))
    }

    @Test
    fun `the same when the download is what meets the change`() = test {
        threeAddons()
        addons.addAddon(NEW)
        pullAddons().getOrThrow()
        assertEquals(listOf(B, META, A, NEW), account.urls)
        assertEquals(account.urls, here())
    }

    @Test
    fun `an add-on added while the list is on its way stays and goes up`() = test {
        threeAddons()
        addonSync.accountAddons = { _, _ ->
            val list = account.addons
            if (NEW !in here()) addons.addAddon(NEW)
            list
        }
        pullAddons().getOrThrow()
        assertEquals(listOf(B, META, A, NEW), here())
        assertEquals(listOf(B, META, A), account.urls)
        withTimeout(10_000) { while (NEW !in account.urls) delay(20) }
        assertEquals(listOf(B, META, A, NEW), account.urls)
    }

    /** Profile 2 has been read here, and another box has added to it since. */
    private suspend fun secondProfileWithNewerList() {
        marks.markAccountRead(AccountSurface.ADDONS, 2, "a")
        AddonPreferences(factory, mockk(relaxed = true) {
            every { activeProfileId } returns MutableStateFlow(2)
            every { activeProfile } returns second
        }).setAddonOrder(listOf(META))
        account.addons = listOf(account.addon(META, 0), account.addon(B, 1))
        account.calls.clear()
    }

    @Test
    fun `a change made during a pull stays with its profile when another one is opened before the pull ends`() = test {
        threeAddons()
        pullAddons().getOrThrow()
        addons.isSyncingFromRemote = true
        addons.addAddon(NEW)
        secondProfileWithNewerList()
        active.value = 2
        addons.isSyncingFromRemote = false
        delay(1_200)
        assertFalse("sync_push_addons" in account.calls)
        assertEquals(listOf(META, B), account.urls)
        assertFalse(marks.hasPending(AccountSurface.ADDONS, 2))
        assertTrue(marks.hasPending(AccountSurface.ADDONS, 1))
    }

    @Test
    fun `nor does a change just before the switch send the other profile's list`() = test {
        threeAddons()
        pullAddons().getOrThrow()
        addons.addAddon(NEW)
        secondProfileWithNewerList()
        active.value = 2
        delay(1_200)
        assertFalse("sync_push_addons" in account.calls)
        assertEquals(listOf(META, B), account.urls)
        assertTrue(marks.hasPending(AccountSurface.ADDONS, 1))
    }

    @Test
    fun `an empty answer without a sign-in is no empty account`() = test {
        threeAddons()
        var accepted = false
        every { auth.clearEffectiveUserIdCache() } answers { accepted = true }
        coEvery { auth.getEffectiveUserId(any()) } answers { if (accepted) null else "a" }
        addonSync.accountAddons = { _, _ -> emptyList() }
        addons.addAddon(NEW)
        assertTrue(addonSync.pushToRemote().isFailure)
        assertTrue(pullAddons().isFailure)
        assertEquals(listOf(B, META, A), account.urls)
        assertFalse(marks.accountRead(AccountSurface.ADDONS, 1, "a"))
    }

    @Test
    fun `without a connection nothing is sent, and nothing is lost once it is back`() = test {
        threeAddons()
        account.offline = true
        addons.addAddon(NEW)
        assertTrue(addonSync.pushToRemote().isFailure)
        assertTrue(pullAddons().isFailure)
        account.offline = false
        pullAddons().getOrThrow()
        assertEquals(listOf(B, META, A, NEW), account.urls)
        assertEquals(account.urls, here())
    }

    @Test
    fun `a full sync whose add-on read failed does not count as read`() = test {
        threeAddons()
        account.offline = true
        assertTrue(pullAddons().isFailure)
        account.offline = false
        assertFalse(marks.accountRead(AccountSurface.ADDONS, 1, "a"))
        addons.addAddon(NEW)
        addonSync.pushToRemote().getOrThrow()
        assertEquals(listOf(B, META, A, NEW), account.urls)
    }

    @Test
    fun `what was removed or moved before the first read comes back`() = test {
        threeAddons()
        addons.removeAddon(META)
        addonSync.pushToRemote().getOrThrow()
        assertEquals(listOf(B, META, A), account.urls)
        pullAddons().getOrThrow()
        assertEquals(listOf(B, META, A), here())
    }

    @Test
    fun `an account without a list takes the box's, starting add-ons and all`() = test {
        addons.addAddon(NEW)
        addonSync.pushToRemote().getOrThrow()
        assertEquals(listOf(META, SUBS, NEW), account.urls)
        addons.removeAddon(SUBS)
        addonSync.pushToRemote().getOrThrow()
        assertEquals(listOf(META, NEW), account.urls)
    }

    @Test
    fun `once the list is here a removal is a removal`() = test {
        threeAddons()
        pullAddons().getOrThrow()
        assertFalse("taking the list over is no change of the viewer's", marks.hasPending(AccountSurface.ADDONS, 1))
        addons.removeAddon(A)
        addonSync.pushToRemote().getOrThrow()
        assertEquals(listOf(B, META), account.urls)
        addons.removeAddon(B)
        pullAddons().getOrThrow()
        assertEquals(listOf(META), account.urls)
        assertEquals(listOf(META), here())
    }

    @Test
    fun `another account on the same box has not been read`() = test {
        threeAddons()
        pullAddons().getOrThrow()
        authState.value = AuthState.FullAccount("b", "b@example.invalid")
        account.addons = listOf(account.addon(A, 0))
        addons.addAddon(NEW)
        addonSync.pushToRemote().getOrThrow()
        assertTrue(A in account.urls && NEW in account.urls)
        assertFalse(marks.accountRead(AccountSurface.ADDONS, 1, "b"))
    }

    @Test
    fun `a restored list goes up whole`() = test {
        threeAddons()
        addonStore.setAddonOrder(listOf(NEW))
        marks.markAccountRead(AccountSurface.ADDONS, 1, "a", writeNow = true)
        marks.mark(AccountSurface.ADDONS, 1, "a", writeNow = true)
        pullAddons().getOrThrow()
        assertEquals(listOf(NEW), account.urls)
    }

    // Plug-in sources

    private val repos = MutableStateFlow(emptyList<PluginRepository>())
    private val pluginSync = PluginSyncService(
        account.rpc, auth, mockk<PluginDataStore> { every { repositories } returns repos }, profiles, identity, marks
    ).also { it.accountPlugins = { _, _ -> account.online { account.plugins } } }

    private fun repo(url: String) = PluginRepository(url, "from box", "$url/manifest.json")

    /** What the plug-in page does with the list, with the sources that answer. */
    private suspend fun pullPlugins(answering: (String) -> Boolean = { true }) = runCatching {
        val remote = pluginSync.getRemoteRepoUrls().getOrThrow().map { it.url.removeSuffix("/manifest.json") }
        repos.value = remote.filter { url -> answering(url) || repos.value.any { it.id == url } }.map(::repo)
        pluginSync.listTakenOver(remote.filter { url -> repos.value.none { it.id == url } }.map { "$it/manifest.json" })
    }

    private fun change(vararg urls: String) {
        repos.value = urls.map(::repo)
        pluginSync.markLocalChange()
    }

    @Test
    fun `a source added before the first read joins the account's`() = test {
        account.plugins = listOf(account.plugin(A, 0), account.plugin(B, 1))
        change("$NEW", A)
        pluginSync.pushToRemote().getOrThrow()
        assertEquals(listOf(A, B, "$NEW/manifest.json"), account.sources)
        assertEquals("from account", account.plugins.first { it.url == A }.name)
        pullPlugins().getOrThrow()
        assertEquals(listOf(A, B, NEW), repos.value.map { it.id })
        change(A, NEW)
        pluginSync.pushToRemote().getOrThrow()
        assertEquals(listOf("$A/manifest.json", "$NEW/manifest.json"), account.sources)
    }

    @Test
    fun `a source that didn't answer stays in the account`() = test {
        account.plugins = listOf(account.plugin(A, 0), account.plugin(B, 1))
        pullPlugins(answering = { it != B }).getOrThrow()
        change(A, NEW)
        pluginSync.pushToRemote().getOrThrow()
        assertEquals(listOf("$A/manifest.json", "$NEW/manifest.json", B), account.sources)
        change(NEW)
        pluginSync.pushToRemote().getOrThrow()
        assertEquals("a removal still counts", listOf("$NEW/manifest.json", B), account.sources)
        pullPlugins().getOrThrow()
        change(NEW)
        pluginSync.pushToRemote().getOrThrow()
        assertEquals(listOf("$NEW/manifest.json"), account.sources)
    }

    // Collections

    private val collectionStore = CollectionsDataStore(mockk(relaxed = true), factory, profiles)
    private val collectionSync = CollectionSyncService(account.rpc, auth, collectionStore, profiles, identity, marks).also { track(it, "scope") }

    private fun collection(id: String, title: String = id) = Collection(id = id, title = title, folders = emptyList())

    private suspend fun accountHas(vararg ids: String) {
        account.collections = collectionStore.exportToJson(ids.map { collection(it) })
    }

    private suspend fun inAccount() = collectionStore.importFromJson(account.collections.orEmpty()).map { it.id to it.title }

    private fun markCollections() = marks.mark(AccountSurface.COLLECTIONS, 1, "a")

    @Test
    fun `a collection made before the first read joins the account's, and a later edit of it counts`() = test {
        accountHas("one", "two")
        collectionStore.addCollection(collection("new"))
        markCollections()
        collectionSync.pushToRemote().getOrThrow()
        assertEquals(listOf("one", "two", "new"), inAccount().map { it.first })
        collectionStore.updateCollection(collection("new", "Renamed"))
        markCollections()
        collectionSync.pullFromRemote().getOrThrow()
        assertEquals(listOf("one" to "one", "two" to "two", "new" to "Renamed"), inAccount())
        assertEquals(inAccount().map { it.first }, collectionStore.getCurrentCollections().map { it.id })
        collectionStore.removeCollection("one")
        markCollections()
        collectionSync.pushToRemote().getOrThrow()
        assertEquals(listOf("two", "new"), inAccount().map { it.first })
    }

    @Test
    fun `an account without collections takes the box's, and a failed read sends nothing`() = test {
        collectionStore.addCollection(collection("new"))
        markCollections()
        account.offline = true
        assertTrue(collectionSync.pushToRemote().isFailure)
        assertEquals(null, account.collections)
        account.offline = false
        collectionSync.pullFromRemote().getOrThrow()
        assertEquals(listOf("new"), inAccount().map { it.first })
        assertTrue(marks.accountRead(AccountSurface.COLLECTIONS, 1, "a"))
    }

    // Home rows

    private var rows = listOf("start")
    private val layout = mockk<LayoutPreferenceDataStore>(relaxed = true).also {
        coEvery { it.getHomeCatalogSettingsState() } returns LocalHomeCatalogSettingsState()
        coEvery { it.exportCatalogSettingsToSyncPayload(any(), any()) } answers {
            SyncHomeCatalogPayload(items = rows.map { id -> SyncCatalogItem("x", "movie", id) })
        }
        coEvery { it.applyCatalogSettingsFromRemote(any()) } answers { rows = firstArg<SyncHomeCatalogPayload>().items.map { it.catalogId } }
    }
    private val homeSync = HomeCatalogSettingsSyncService(
        account.rpc, auth, layout, profiles,
        mockk { every { getInstalledAddons() } returns flowOf(emptyList()) }, mockk(relaxed = true), identity, marks
    ).also { track(it, "scope") }

    private fun moveRows(vararg ids: String) {
        rows = ids.toList()
        marks.mark(AccountSurface.HOME_LAYOUT, 1, "a")
    }

    private fun homeInAccount() = kotlinx.serialization.json.Json.parseToJsonElement(account.home!!).jsonObject
        .getValue("items").jsonArray.map { it.jsonObject.getValue("catalog_id").jsonPrimitive.content }

    @Test
    fun `rows moved before the first read give way to the account's`() = test {
        account.home = """{"items":[{"addon_id":"x","type":"movie","catalog_id":"mine"},{"addon_id":"x","type":"movie","catalog_id":"other"}]}"""
        moveRows("start", "moved")
        homeSync.pushToRemote().getOrThrow()
        assertEquals(listOf("mine", "other"), homeInAccount())
        assertEquals(listOf("mine", "other"), rows)
        assertFalse(marks.hasPending(AccountSurface.HOME_LAYOUT, 1))
        moveRows("other", "mine")
        homeSync.pullFromRemote().getOrThrow()
        assertEquals("after it a move counts", listOf("other", "mine"), homeInAccount())
    }

    @Test
    fun `an account without rows takes the box's, also when none were changed`() = test {
        homeSync.pushToRemote().getOrThrow()
        assertEquals(listOf("start"), homeInAccount())
        moveRows("a", "b")
        homeSync.pushToRemote().getOrThrow()
        assertEquals(listOf("a", "b"), homeInAccount())
    }

    @Test
    fun `rows that can't be read are not replaced`() = test {
        account.home = """{"items":"damaged"}"""
        moveRows("start", "moved")
        homeSync.pushToRemote()
        homeSync.pullFromRemote()
        assertEquals("""{"items":"damaged"}""", account.home)
        assertTrue(marks.hasPending(AccountSurface.HOME_LAYOUT, 1))
    }

    // Service keys

    private val debrid = DebridSettingsDataStore(factory, profiles)
    private val mdb = MDBListSettingsDataStore(factory, profiles)
    private val skip = AnimeSkipSettingsDataStore(factory, profiles)

    private suspend fun torbox() = debrid.settings.first().torboxApiKey
    private suspend fun mdbKey() = mdb.settings.first().apiKey
    private suspend fun skipId() = skip.clientId.first()

    private fun keySync() = ProviderCredentialSyncService(
        account.rpc, auth, profiles, debrid, mdb, skip, identity, marks
    ).also { track(it, "scope") }

    private fun threeKeys() = account.keys.putAll(mapOf("debrid:torbox" to "tb", "mdblist" to "mdb", "animeskip" to "skip"))

    @Test
    fun `a key typed before the first read leaves the other services' keys alone`() = test {
        threeKeys()
        debrid.setProviderApiKey("premiumize", "pm")
        marks.mark(AccountSurface.PROVIDER_KEYS, 1, "a", parts = setOf("debrid:premiumize"))
        keySync().syncFromRemote(1).getOrThrow()
        assertEquals(mapOf("debrid:torbox" to "tb", "mdblist" to "mdb", "animeskip" to "skip", "debrid:premiumize" to "pm"), account.keys.toMap())
        assertEquals("tb" to "mdb", torbox() to mdbKey())
    }

    @Test
    fun `a backup with one key keeps the account's three`() = test {
        threeKeys()
        debrid.setProviderApiKey("torbox", "restored")
        marks.mark(AccountSurface.PROVIDER_KEYS, 1, "a", writeNow = true)
        keySync().syncFromRemote(1).getOrThrow()
        assertEquals("restored", account.keys["debrid:torbox"])
        assertEquals("mdb" to "skip", account.keys["mdblist"] to account.keys["animeskip"])
        assertEquals("mdb" to "skip", mdbKey() to skipId())
    }

    @Test
    fun `a key taken out here is taken out of the account, also after a restart`() = test {
        threeKeys()
        debrid.setProviderApiKey("torbox", "tb")
        skip.setClientId("skip")
        marks.mark(AccountSurface.PROVIDER_KEYS, 1, "a", parts = setOf("mdblist"))
        keySync().syncFromRemote(1).getOrThrow()
        assertEquals("", account.keys["mdblist"])
        assertEquals("tb" to "skip", account.keys["debrid:torbox"] to account.keys["animeskip"])
    }

    @Test
    fun `a key from another box is not emptied by a change to a different one here`() = test {
        account.keys["debrid:torbox"] = "tb"
        debrid.setProviderApiKey("torbox", "tb")
        val sync = keySync()
        sync.syncFromRemote(1).getOrThrow()
        delay(700)
        account.keys["mdblist"] = "from the other box"
        debrid.setProviderApiKey("torbox", "tb2")
        withTimeout(10_000) { while (account.keys["debrid:torbox"] != "tb2") delay(20) }
        assertEquals("from the other box", account.keys["mdblist"])
    }
}
