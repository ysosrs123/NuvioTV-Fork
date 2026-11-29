package com.nuvio.tv.core.backup

import com.nuvio.tv.core.usenet.UsenetSourceConfiguration
import com.nuvio.tv.core.usenet.UsenetSourceSettings
import java.io.IOException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** What a backup needs of built-in Usenet's sources, which are encrypted with a key that never leaves the box. */
internal interface BackupUsenetSourceStore {
    val available: Boolean
    val saveFailures: Int
    fun read(profileId: Int): UsenetSourceConfiguration
    fun isUnreadable(profileId: Int): Boolean
    fun update(value: UsenetSourceConfiguration, profileId: Int)
    fun awaitWrites()
}

internal fun UsenetSourceSettings.asBackupStore(): BackupUsenetSourceStore {
    val settings = this
    return object : BackupUsenetSourceStore {
        override val available get() = settings.available
        override val saveFailures get() = settings.saveFailures.value
        override fun read(profileId: Int) = settings.read(profileId)
        override fun isUnreadable(profileId: Int) = settings.isUnreadable(profileId)
        override fun update(value: UsenetSourceConfiguration, profileId: Int) = settings.update(value, profileId)
        override fun awaitWrites() = settings.awaitWrites()
    }
}

/**
 * Providers and indexers go into the backup as text, one entry per profile, and come back through their owner,
 * which encrypts them again with the new box's own key.
 */
internal object BackupUsenet {
    const val STORE = "usenet_sources"

    private val json = Json { ignoreUnknownKeys = true }

    fun collect(store: BackupUsenetSourceStore, profileIds: List<Int>): List<BackupEntry> {
        if (!store.available) return emptyList()
        return profileIds.mapNotNull { profileId ->
            val value = runCatching { store.read(profileId) }.getOrNull() ?: return@mapNotNull null
            if (store.isUnreadable(profileId) || value == UsenetSourceConfiguration()) return@mapNotNull null
            BackupEntry(BackupStoreKind.USENET_SOURCES, STORE, profileId, text = json.encodeToString(value))
        }
    }

    /** False when nothing was written: Usenet is not offered here, or the entry is not Usenet's. */
    fun restore(store: BackupUsenetSourceStore, entry: BackupEntry): Boolean {
        if (entry.kind != BackupStoreKind.USENET_SOURCES || entry.store != STORE) return false
        if (!store.available) return false
        val profileId = entry.profileId ?: return false
        val text = entry.text ?: return false
        val value = json.decodeFromString<UsenetSourceConfiguration>(text)
        val failuresBefore = store.saveFailures
        store.update(value, profileId)
        store.awaitWrites()
        if (store.saveFailures != failuresBefore) throw IOException("could not save $STORE")
        return true
    }
}
