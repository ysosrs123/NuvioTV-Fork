package com.nuvio.tv.core.backup

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.sync.AccountSurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupAddressesTest {
    private val plugins = BackupCatalog.spec(BackupStoreKind.PROFILE_STORE, "plugin_settings")!!
    private val badges = BackupCatalog.spec(BackupStoreKind.PROFILE_STORE, "stream_badge_settings")!!
    private val publicList = "https://raw.githubusercontent.com/someone/plugins/main/manifest.json"
    private val privateList = "https://plugins.example/u/a1b2c3d4e5f6a7b8c9d0/manifest.json"

    private fun repositories(url: String) = BackupValue.Text("""[{"id":"1","name":"List","url":"$url"}]""")
    private fun stored(name: String) = stringPreferencesKey(name)

    @Test
    fun `public addresses are not private`() {
        listOf(
            publicList,
            "https://example.com/badges.json",
            "http://192.168.1.20:8080/plugins/manifest.json",
            "https://example.com/stream-badges-collection-2026/v2/list.json"
        ).forEach { assertFalse(it, BackupAddresses.holdsPrivate(it)) }
    }

    @Test
    fun `an address with a sign-in, a question part or a key is private`() {
        listOf(
            privateList,
            "https://me:pass@example.com/list.json",
            "https://example.com/list.json?token=abc",
            "https://example.com/0b0f6a52-1c1e-4b7e-9a55-6f0e5b1c2d3e/manifest.json",
            "https://example.com/abcdefghijklmnopqrstuvwxyzabcdefghijklmnopqr/manifest.json"
        ).forEach { assertTrue(it, BackupAddresses.holdsPrivate(it)) }
    }

    @Test
    fun `an address written with escaped slashes is read the same`() {
        assertTrue(BackupAddresses.holdsPrivate("{\"url\":\"${privateList.replace("/", "\\/")}\"}"))
        assertFalse(BackupAddresses.holdsPrivate("{\"url\":\"${publicList.replace("/", "\\/")}\"}"))
    }

    @Test
    fun `the picture of a badge does not make its list private`() {
        val rules = """{"imports":[{"sourceUrl":"$publicList","filters":[{"imageURL":"https://img.example/a1b2c3d4e5f6a7b8c9d0.png?x=1"}]}]}"""
        assertFalse(BackupAddresses.holdsPrivate(rules))
    }

    @Test
    fun `public lists stay with the settings, one private address seals them all`() {
        val scrapers = BackupValue.Text("[]")
        val public = BackupCatalog.split(plugins, mapOf("repositories" to repositories(publicList), "scrapers" to scrapers))
        assertEquals(setOf(BackupPart.SETTINGS), public.keys)

        val private = BackupCatalog.split(
            plugins,
            mapOf("repositories" to repositories(privateList), "scrapers" to scrapers, "plugins_enabled" to BackupValue.Flag(true))
        )
        assertEquals(setOf("repositories", "scrapers"), private.getValue(BackupPart.SECRETS).keys)
        assertEquals(setOf("plugins_enabled"), private.getValue(BackupPart.SETTINGS).keys)
    }

    @Test
    fun `the chosen badge list is sealed with its rules`() {
        val split = BackupCatalog.split(
            badges,
            mapOf("stream_badge_rules" to BackupValue.Text("""{"sourceUrl":"$privateList"}"""), "player_badge_source" to BackupValue.Text("own"))
        )
        assertEquals(setOf(BackupPart.SECRETS), split.keys)
    }

    @Test
    fun `what was typed into a plugin is always sealed and older backups still bring it back`() {
        val typed = mapOf("scraper_settings" to BackupValue.Text("""{"a":{"key":"abc"}}"""))
        assertEquals(setOf(BackupPart.SECRETS), BackupCatalog.split(plugins, typed).keys)

        val prefs = mutablePreferencesOf()
        prefs.replacePart(plugins, BackupPart.SETTINGS, typed)
        assertEquals("""{"a":{"key":"abc"}}""", prefs[stored("scraper_settings")])
    }

    @Test
    fun `a sealed list comes back with the PIN`() {
        val prefs = mutablePreferencesOf()
        prefs.replacePart(plugins, BackupPart.SETTINGS, emptyMap())
        prefs.replacePart(plugins, BackupPart.SECRETS, mapOf("repositories" to BackupValue.Text("saved")))
        assertEquals("saved", prefs[stored("repositories")])
    }

    @Test
    fun `without the PIN the lists on the box stay`() {
        val prefs = mutablePreferencesOf(stored("repositories") to "mine", stored("plugin_provider_plays") to "old")
        prefs.replacePart(plugins, BackupPart.SETTINGS, emptyMap())
        assertEquals("mine", prefs[stored("repositories")])
        assertNull(prefs[stored("plugin_provider_plays")])
    }

    @Test
    fun `the account gets the plugin list only when the backup brought one`() {
        fun entry(vararg keys: String) =
            BackupEntry(BackupStoreKind.PROFILE_STORE, "plugin_settings", 2, keys.associateWith { BackupValue.Text("[]") })

        assertNull(restoredProfileStore(BackupPart.SETTINGS, entry("plugins_enabled"), true))
        listOf(BackupPart.SETTINGS, BackupPart.SECRETS).forEach { part ->
            val store = restoredProfileStore(part, entry("repositories"), true)!!
            assertEquals(setOf(AccountSurface.PLUGINS to 2), restoredAccountSurfaces(setOf(store)))
        }
    }
}
