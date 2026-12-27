package com.nuvio.tv.core.sync

import android.content.Context
import android.content.SharedPreferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.TestPreferencesStore
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.domain.model.AuthState
import com.nuvio.tv.domain.model.UserProfile
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.result.PostgrestResult
import io.github.jan.supabase.serializer.KotlinXSerializer
import io.ktor.http.Headers
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** Which changes still count as unsent when Arc is closed before they reached the account. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfileSettingsUnsentChangeTest {
    private val dispatcher = StandardTestDispatcher()
    private val theme = stringPreferencesKey("theme")
    private val font = stringPreferencesKey("font")

    /** Kept on the box when the account's copy doesn't have it, and then sent there. */
    private val cardStyle = stringPreferencesKey("continue_watching_card_style")
    private val stores = mutableMapOf<String, TestPreferencesStore>()
    private val notes = Notes()
    private lateinit var account: JsonObject
    private var offline = false
    private var uploadsTried = 0
    private var duringDownload: suspend () -> Unit = {}
    private var running: CoroutineScope? = null
    private lateinit var service: ProfileSettingsSyncService

    @Before
    fun setUp() {
        mockkStatic(Dispatchers::class)
        every { Dispatchers.IO } returns dispatcher
    }

    @After
    fun tearDown() {
        close()
        unmockkStatic(Dispatchers::class)
    }

    @Test
    fun `a change made right after a download survives closing Arc`() = runTest(dispatcher) {
        boxInUse()
        account = copy(theme = "two")
        pull()
        letPass(300)
        store("theme_settings").edit { it[font] = "mine" }
        letPass(100)

        close()
        start()
        pull()
        settle()

        assertEquals("mine", store("theme_settings").value[font])
        assertEquals("mine", sent("theme_settings", font.name))
        assertEquals("two", sent("theme_settings", theme.name))
    }

    @Test
    fun `a change taken back again doesn't send this box's older settings later`() = runTest(dispatcher) {
        boxInUse()
        account = copy(theme = "one", cardStyle = null)
        pull()
        offline = true
        letPass(300)
        store("theme_settings").edit { it[font] = "mine" }
        letPass(300)
        store("theme_settings").edit { it.remove(font) }
        settle()

        anotherBoxWinsAtTheNextStart()
    }

    @Test
    fun `a change taken back after it was already sent reaches the account too`() = runTest(dispatcher) {
        for (downloaded in listOf("one", "two")) {
            boxInUse()
            account = copy(theme = downloaded, cardStyle = null)
            pull()
            letPass(300)
            store("theme_settings").edit { it[font] = "mine" }
            letPass(300)
            pull()
            assertEquals("mine", sent("theme_settings", font.name))
            letPass(300)
            store("theme_settings").edit { it.remove(font) }
            settle()

            assertEquals("after $downloaded", null, sent("theme_settings", font.name))
            pull()
            assertEquals("after $downloaded", null, store("theme_settings").value[font])
            close()
        }
    }

    @Test
    fun `parts this box doesn't know cause no second upload after a change was sent`() = runTest(dispatcher) {
        boxInUse()
        val foreign = buildJsonObject { put("type", "string"); put("value", "theirs") }
        val copy = copy(theme = "two", cardStyle = null)
        val features = copy.getValue("features").jsonObject
        val ofANewerVersion = JsonObject(features.getValue("theme_settings").jsonObject + ("newer_setting" to foreign))
        val ofAnotherApp = JsonObject(mapOf("player_preference" to foreign, "another_apps_setting" to foreign))
        account = JsonObject(copy + ("features" to JsonObject(features + mapOf(
            "theme_settings" to ofANewerVersion, "player_settings" to ofAnotherApp, "newer_settings" to JsonObject(mapOf("key" to foreign))
        ))))
        pull()
        letPass(300)
        store("theme_settings").edit { it[font] = "mine" }
        letPass(300)
        pull()
        assertEquals("mine", sent("theme_settings", font.name))
        assertEquals("theirs", sent("theme_settings", "newer_setting"))
        offline = true
        settle()

        assertEquals(1, uploadsTried)
        anotherBoxWinsAtTheNextStart()
    }

    @Test
    fun `an upload Arc makes by itself is no change of the viewer's when it fails`() = runTest(dispatcher) {
        boxInUse()
        account = copy(theme = "two", cardStyle = null)
        pull()
        offline = true
        settle()

        anotherBoxWinsAtTheNextStart()
        assertEquals("sent in the end", "POSTER", sent("layout_settings", cardStyle.name))
    }

    @Test
    fun `a change the download went over isn't noted any more`() = runTest(dispatcher) {
        boxInUse()
        account = copy(theme = "two")
        duringDownload = { duringDownload = {}; store("theme_settings").edit { it[theme] = "mine" }; delay(100) }
        pull()
        settle()

        anotherBoxWinsAtTheNextStart()
    }

    /** Arc is closed, another box changes the theme, and Arc starts here again. */
    private suspend fun TestScope.anotherBoxWinsAtTheNextStart() {
        close()
        offline = false
        account = copy(theme = "three", cardStyle = null)
        start()
        runCurrent()
        pull()
        settle()

        assertEquals("three", store("theme_settings").value[theme])
        assertEquals("three", sent("theme_settings", theme.name))
        assertEquals("POSTER", store("layout_settings").value[cardStyle])
    }

    private suspend fun TestScope.boxInUse() {
        store("theme_settings").edit { it[theme] = "one" }
        store("layout_settings").edit { it[cardStyle] = "POSTER" }
        account = copy(theme = "one")
        start()
        pull()
        settle()
    }

    private fun TestScope.letPass(ms: Long) {
        runCurrent()
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun TestScope.settle() = letPass(5_000)

    private suspend fun pull() = service.pullCurrentProfileFromRemote().getOrThrow()

    private fun close() {
        running?.cancel()
        running = null
    }

    private fun store(name: String) = stores.getOrPut(name) { TestPreferencesStore() }

    private fun sent(feature: String, key: String): String? =
        account.getValue("features").jsonObject[feature]?.jsonObject?.get(key)?.jsonObject?.getValue("value")?.jsonPrimitive?.content

    private fun copy(theme: String, cardStyle: String? = "POSTER") = buildJsonObject {
        fun text(value: String) = buildJsonObject { put("type", "string"); put("value", value) }
        put("version", 1)
        put("features", buildJsonObject {
            put("theme_settings", buildJsonObject { put("theme", text(theme)) })
            put("layout_settings", buildJsonObject { if (cardStyle != null) put("continue_watching_card_style", text(cardStyle)) })
        })
    }

    /** Arc starts: the settings and the sync's notes are what they were, nothing else is. */
    private fun start() {
        val factory = mockk<ProfileDataStoreFactory>()
        every { factory.get(any(), any()) } answers { store(secondArg()) }
        every { factory.corruptedFileNames } returns mutableSetOf()
        val primary = UserProfile(1, "Primary", "#000000")
        val profiles = mockk<ProfileManager>()
        every { profiles.activeProfileId } returns MutableStateFlow(1)
        every { profiles.profiles } returns MutableStateFlow(listOf(primary))
        every { profiles.activeProfile } returns primary
        val auth = mockk<AuthManager>(relaxed = true)
        every { auth.isAuthenticated } returns true
        every { auth.currentUserId } returns "user-a"
        every { auth.hasLiveSession() } returns true
        every { auth.authState } returns MutableStateFlow(AuthState.FullAccount("user-a", "a@example.com"))
        val identity = mockk<SyncClientIdentity>()
        every { identity.currentClientId() } returns "unsent-change-test"
        val postgrest = mockk<Postgrest>()
        every { postgrest.serializer } returns KotlinXSerializer()
        coEvery { postgrest.rpc(any(), any<JsonObject>()) } coAnswers {
            if (firstArg<String>() == "sync_push_profile_settings_blob") uploadsTried++
            if (offline) error("Network unavailable")
            val response = when (firstArg<String>()) {
                "sync_push_profile_settings_blob" -> {
                    account = secondArg<JsonObject>().getValue("p_settings_json").jsonObject
                    ""
                }
                "sync_pull_profile_settings_blob" -> {
                    val saved = account
                    duringDownload()
                    JsonArray(listOf(buildJsonObject { put("profile_id", 1); put("settings_json", saved) })).toString()
                }
                else -> error("Unexpected RPC")
            }
            PostgrestResult(response, Headers.Empty, postgrest)
        }
        val context = mockk<Context>()
        every { context.getSharedPreferences(any(), any()) } returns notes
        service = ProfileSettingsSyncService(
            auth, postgrest, profiles, factory, identity,
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), ProfileSettingsSyncStateStore(context), mockk(relaxed = true)
        )
        running = ProfileSettingsSyncService::class.java.getDeclaredField("scope").apply { isAccessible = true }.get(service) as CoroutineScope
    }

    private class Notes : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()
        override fun getAll(): MutableMap<String, *> = values.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = key in values
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val changes = mutableListOf<() -> Unit>()
            private fun put(key: String?, value: Any?) = apply { changes += { values[key!!] = value } }
            override fun putString(key: String?, value: String?) = put(key, value)
            override fun putStringSet(key: String?, values: MutableSet<String>?) = put(key, values)
            override fun putInt(key: String?, value: Int) = put(key, value)
            override fun putLong(key: String?, value: Long) = put(key, value)
            override fun putFloat(key: String?, value: Float) = put(key, value)
            override fun putBoolean(key: String?, value: Boolean) = put(key, value)
            override fun remove(key: String?) = apply { changes += { values.remove(key) } }
            override fun clear() = apply { changes += { values.clear() } }
            override fun commit(): Boolean { changes.forEach { it() }; return true }
            override fun apply() { commit() }
        }
    }
}
