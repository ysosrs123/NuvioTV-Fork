package com.nuvio.tv.core.backup

import com.nuvio.tv.core.usenet.UsenetIndexer
import com.nuvio.tv.core.usenet.UsenetProvider
import com.nuvio.tv.core.usenet.UsenetSourceConfiguration
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupUsenetTest {
    private class FakeSources(
        override val available: Boolean = true,
        val saved: MutableMap<Int, UsenetSourceConfiguration> = mutableMapOf(),
        val unreadable: Set<Int> = emptySet(),
        val failSaves: Boolean = false
    ) : BackupUsenetSourceStore {
        var updates = 0
        override var saveFailures = 0
        override fun read(profileId: Int) =
            if (profileId in unreadable) UsenetSourceConfiguration() else saved[profileId] ?: UsenetSourceConfiguration()
        override fun isUnreadable(profileId: Int) = profileId in unreadable
        override fun update(value: UsenetSourceConfiguration, profileId: Int) {
            value.validate()
            updates++
            if (failSaves) saveFailures++ else saved[profileId] = value
        }
        override fun awaitWrites() = Unit
    }

    private val sources = UsenetSourceConfiguration(
        enabled = true,
        firstUseAccepted = true,
        providers = listOf(
            UsenetProvider(id = "p1", name = "Main", host = "news.example.com", username = "viewer", password = "nntp-secret", connections = 30),
            UsenetProvider(id = "p2", name = "Fill", host = "fill.example.net", port = 119, tls = false, password = "fill-secret", priority = 2)
        ),
        indexers = listOf(
            UsenetIndexer(id = "i1", name = "Indexer", apiUrl = "https://indexer.example.org", apiKey = "abc123", apiPath = "/api")
        ),
        maxResults = 100
    )

    private fun roundTrip(entries: List<BackupEntry>): List<BackupEntry> =
        BackupFormat.decodeEntries(BackupFormat.encodeEntries(entries))

    @Test
    fun `sources go sealed and engine tuning goes with the settings`() {
        val spec = requireNotNull(BackupCatalog.spec(BackupStoreKind.USENET_SOURCES, BackupUsenet.STORE))
        assertEquals(BackupPart.SECRETS, spec.part)
        assertEquals(BackupPart.SECRETS, BackupCatalog.partFor(spec, "profile_1"))
        val performance = requireNotNull(BackupCatalog.spec(BackupStoreKind.PREFS, "usenet_performance"))
        assertEquals(BackupPart.DEVICE, BackupCatalog.partFor(performance, "profile"))
        assertEquals(BackupPart.DEVICE, BackupCatalog.partFor(performance, "readAhead"))
        listOf(
            "maxConnections", "prewarmOnLaunch", "fastMkvStartup", "fastNzbFetch", "prefetchResults", "cacheNzb",
            "allowPrivateNetwork", "holeFilling", "maxMissingArticles", "maxConsecutiveMissing", "fallbackEnabled",
            "fallbackMaxAttempts", "searchUserAgent", "downloadUserAgent", "userAgent"
        ).forEach { assertEquals(it, BackupPart.SETTINGS, BackupCatalog.partFor(performance, it)) }
    }

    @Test
    fun `caches and diagnostics are not backed up`() {
        val names = BackupCatalog.stores.map { it.name }.toSet()
        listOf("usenet_indexer_state", "usenet_unplayable_releases", "usenet_source_stats", "usenet_startup_diagnostics")
            .forEach { assertTrue(it, it !in names) }
        assertNull(BackupCatalog.spec(BackupStoreKind.PREFS, "usenet_sources"))
    }

    @Test
    fun `two providers and an indexer come back on a new box`() {
        val oldBox = FakeSources(saved = mutableMapOf(1 to sources, 2 to sources.copy(enabled = false)))
        val entries = roundTrip(BackupUsenet.collect(oldBox, listOf(1, 2, 3)))
        assertEquals(listOf(1, 2), entries.map { it.profileId })
        assertTrue(entries.all { it.kind == BackupStoreKind.USENET_SOURCES && it.values.isEmpty() })
        BackupRestoreChecks.validate(mapOf(BackupPart.SECRETS to entries), setOf(BackupPart.SECRETS))

        val newBox = FakeSources()
        entries.forEach { assertTrue(BackupUsenet.restore(newBox, it)) }
        assertEquals(sources, newBox.saved[1])
        assertEquals("nntp-secret", newBox.saved.getValue(1).providers[0].password)
        assertEquals("abc123", newBox.saved.getValue(1).indexers[0].apiKey)
        assertEquals(sources.copy(enabled = false), newBox.saved[2])
    }

    @Test
    fun `nothing is read or written where Usenet is not offered`() {
        val withoutUsenet = FakeSources(available = false, saved = mutableMapOf(1 to sources))
        assertTrue(BackupUsenet.collect(withoutUsenet, listOf(1)).isEmpty())

        val entry = BackupUsenet.collect(FakeSources(saved = mutableMapOf(1 to sources)), listOf(1)).single()
        val target = FakeSources(available = false)
        assertFalse(BackupUsenet.restore(target, entry))
        assertEquals(0, target.updates)
    }

    @Test
    fun `a profile whose sources cannot be decrypted is skipped`() {
        val box = FakeSources(saved = mutableMapOf(1 to sources), unreadable = setOf(2))
        assertEquals(listOf(1), BackupUsenet.collect(box, listOf(1, 2)).map { it.profileId })
    }

    @Test
    fun `a box where Usenet was never set up gives nothing to write`() {
        val entries = roundTrip(BackupUsenet.collect(FakeSources(), listOf(1, 2)))
        assertTrue(entries.isEmpty())
        val target = FakeSources()
        entries.forEach { BackupUsenet.restore(target, it) }
        assertEquals(0, target.updates)
        assertTrue(target.saved.isEmpty())
    }

    @Test
    fun `an older backup without Usenet leaves the set-up on the box alone`() {
        val older = roundTrip(
            listOf(
                BackupEntry(BackupStoreKind.PROTECTED, "media_servers", 1, text = "{}"),
                BackupEntry(BackupStoreKind.PREFS, "real_debrid_tokens", values = mapOf("access_token" to BackupValue.Text("t")))
            )
        )
        BackupRestoreChecks.validate(mapOf(BackupPart.SECRETS to older), setOf(BackupPart.SECRETS))
        val box = FakeSources(saved = mutableMapOf(1 to sources))
        older.forEach { assertFalse(BackupUsenet.restore(box, it)) }
        assertEquals(0, box.updates)
        assertEquals(sources, box.saved[1])
    }

    @Test(expected = IOException::class)
    fun `a save that does not reach storage counts as failed`() {
        val entry = BackupUsenet.collect(FakeSources(saved = mutableMapOf(1 to sources)), listOf(1)).single()
        BackupUsenet.restore(FakeSources(failSaves = true), entry)
    }

    @Test(expected = BackupFormatException::class)
    fun `an entry without a profile is refused before anything is written`() {
        val entry = BackupEntry(BackupStoreKind.USENET_SOURCES, BackupUsenet.STORE, text = "{}")
        BackupRestoreChecks.validate(mapOf(BackupPart.SECRETS to listOf(entry)), setOf(BackupPart.SECRETS))
    }
}
