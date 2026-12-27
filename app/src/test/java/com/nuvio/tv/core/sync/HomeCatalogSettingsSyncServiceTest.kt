package com.nuvio.tv.core.sync

import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.CollectionsDataStore
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.CatalogDescriptor
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.WatchedTitlesMode
import com.nuvio.tv.domain.repository.AddonRepository
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.result.PostgrestResult
import io.github.jan.supabase.serializer.KotlinXSerializer
import io.ktor.http.Headers
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCatalogSettingsSyncServiceTest {
    @Test
    fun sharedSettingsMergePreservesUnknownRemoteFields() {
        val remote = buildJsonObject {
            put("future_setting", "preserved")
            put("hide_unreleased_content", false)
        }
        val local = buildJsonObject {
            put("hide_unreleased_content", true)
        }

        val merged = mergeHomeCatalogSettingsJson(remote, local)

        assertEquals("preserved", merged.getValue("future_setting").jsonPrimitive.content)
        assertEquals(true, merged.getValue("hide_unreleased_content").jsonPrimitive.content.toBoolean())
    }

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun watchedTitlesFromAnotherDeviceWinWhenTheBlobCarriesThem() {
        val remote = buildJsonObject {
            put("watched_titles_mode", "HIDE")
            put("items", buildJsonArray { })
        }
        val local = SyncHomeCatalogPayload(watchedTitlesMode = WatchedTitlesMode.DIM.name)

        val decoded = decodeHomeCatalogPayloadPreservingLocal(json, remote, local)

        assertEquals(WatchedTitlesMode.HIDE.name, decoded.watchedTitlesMode)
    }

    @Test
    fun aBlobWithoutWatchedTitlesKeepsTheLocalChoice() {
        val remote = buildJsonObject {
            put("hide_unreleased_content", true)
            put("items", buildJsonArray { })
        }
        val local = SyncHomeCatalogPayload(watchedTitlesMode = WatchedTitlesMode.HIDE.name)

        val decoded = decodeHomeCatalogPayloadPreservingLocal(json, remote, local)

        assertEquals(WatchedTitlesMode.HIDE.name, decoded.watchedTitlesMode)
        assertEquals(true, decoded.hideUnreleasedContent)
    }

    @Test
    fun aRowOfAnAddonThatIsOffIsStillInWhatThisBoxSends() = runBlocking {
        val remote = """[{"profile_id":1,"settings_json":{"items":[
            {"addon_id":"on","type":"movie","catalog_id":"a","order":0},
            {"addon_id":"off","type":"movie","catalog_id":"x","order":1,"enabled":false,"custom_title":"Mine"}]}}]"""
        val calls = mutableListOf<Pair<String, JsonObject>>()
        val service = service(remote, calls, listOf(addon("on", "a"), addon("off", "x").copy(enabled = false)))

        assertTrue(service.pushToRemote().isSuccess)

        assertEquals(listOf("sync_pull_home_catalog_settings", "sync_push_home_catalog_settings"), calls.map { it.first })
        val sent = json.decodeFromJsonElement(SyncHomeCatalogPayload.serializer(), calls.last().second.getValue("p_settings_json")).items
        assertEquals(listOf("a", "x"), sent.map { it.catalogId })
        assertEquals("Mine", sent.last().customTitle)
        assertEquals(false, sent.last().enabled)
    }

    @Test
    fun withEveryAddonThereNothingIsAskedOfTheAccountFirst() = runBlocking {
        val calls = mutableListOf<Pair<String, JsonObject>>()

        assertTrue(service("[]", calls, listOf(addon("on", "a"))).pushToRemote().isSuccess)

        assertEquals(listOf("sync_push_home_catalog_settings"), calls.map { it.first })
    }

    @Test
    fun nothingIsSentOverRowsThatCannotBeDecoded() = runBlocking {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        val installed = listOf(addon("on", "a"), addon("off", "x").copy(enabled = false))
        val service = service("""[{"profile_id":1,"settings_json":{"items":"broken"}}]""", calls, installed)

        assertTrue(service.pushToRemote().isFailure)

        assertEquals(listOf("sync_pull_home_catalog_settings"), calls.map { it.first })
    }

    @Test
    fun anAccountWithoutRowsTakesWhatThisBoxHas() = runBlocking {
        val installed = listOf(addon("on", "a"), addon("off", "x").copy(enabled = false))
        for (remote in listOf("[]", """[{"profile_id":1,"settings_json":{}}]""")) {
            val calls = mutableListOf<Pair<String, JsonObject>>()

            assertTrue(service(remote, calls, installed).pushToRemote().isSuccess)

            assertEquals("sync_push_home_catalog_settings", calls.last().first)
        }
    }

    @Test
    fun beforeTheFirstReadTheAccountsRowsAreTakenAndNoneSent() = runBlocking {
        val remote = """[{"profile_id":1,"settings_json":{"items":[{"addon_id":"off","type":"movie","catalog_id":"x","order":0}]}}]"""
        val calls = mutableListOf<Pair<String, JsonObject>>()
        val installed = listOf(addon("on", "a"), addon("off", "x").copy(enabled = false))

        assertTrue(service(remote, calls, installed, accountRead = false).pushToRemote().isSuccess)

        assertEquals(listOf("sync_pull_home_catalog_settings"), calls.map { it.first })
    }

    @Test
    fun nothingIsSentWhenTheAccountsRowsCannotBeRead() = runBlocking {
        val calls = mutableListOf<Pair<String, JsonObject>>()
        val service = service(null, calls, listOf(addon("on", "a"), addon("off", "x").copy(enabled = false)))

        assertTrue(service.pushToRemote().isFailure)

        assertEquals(listOf("sync_pull_home_catalog_settings"), calls.map { it.first })
    }

    private fun addon(id: String, row: String) = Addon(
        id = id, name = id, version = "1.0.0", description = null, logo = null, baseUrl = "https://$id.example",
        catalogs = listOf(CatalogDescriptor(type = ContentType.MOVIE, id = row, name = row, showInHome = true, hasExplicitShowInHome = true)),
        types = listOf(ContentType.MOVIE), resources = emptyList()
    )

    private fun service(remote: String?, calls: MutableList<Pair<String, JsonObject>>, installed: List<Addon>, accountRead: Boolean = true): HomeCatalogSettingsSyncService {
        val auth = mockk<AuthManager>(relaxed = true)
        every { auth.authState } returns MutableStateFlow(AuthState.FullAccount("a", "a@example.com"))
        coEvery { auth.refreshSessionIfJwtExpired(any()) } returns false
        val profiles = mockk<ProfileManager> { every { activeProfileId } returns MutableStateFlow(1) }
        val layout = mockk<LayoutPreferenceDataStore>(relaxed = true)
        coEvery { layout.getHomeCatalogSettingsState() } returns LocalHomeCatalogSettingsState()
        coEvery { layout.exportCatalogSettingsToSyncPayload(any(), any(), any()) } answers {
            buildHomeCatalogSyncPayload(firstArg(), secondArg(), LocalHomeCatalogSettingsState(), thirdArg())
        }
        val addons = mockk<AddonRepository> { every { getInstalledAddons() } returns flowOf(installed) }
        val collections = mockk<CollectionsDataStore> { coEvery { getCurrentCollections() } returns emptyList() }
        val postgrest = mockk<Postgrest>()
        every { postgrest.serializer } returns KotlinXSerializer()
        coEvery { postgrest.rpc(any(), any<JsonObject>()) } answers {
            val name = firstArg<String>()
            calls += name to secondArg()
            if (remote == null && name.startsWith("sync_pull")) error("Network unavailable")
            PostgrestResult(if (name.startsWith("sync_pull")) remote.orEmpty() else "", Headers.Empty, postgrest)
        }
        val identity = mockk<SyncClientIdentity> { every { currentClientId() } returns "test" }
        val marks = mockk<AccountPendingChanges>(relaxed = true) {
            every { accountRead(any(), any(), any()) } returns accountRead
            every { pending(any(), any()) } returns null
        }
        return HomeCatalogSettingsSyncService(postgrest, auth, layout, profiles, addons, collections, identity, marks)
    }

    @Test
    fun unknownWatchedTitlesValuesFallBackToShow() {
        assertEquals(WatchedTitlesMode.SHOW, WatchedTitlesMode.fromStored("SOMETHING_NEW"))
        assertEquals(WatchedTitlesMode.SHOW, WatchedTitlesMode.fromStored(null))
        assertEquals(WatchedTitlesMode.DIM, WatchedTitlesMode.fromStored("dim"))
    }
}
