package com.nuvio.tv.data.stash

import android.content.Context
import com.nuvio.tv.core.profile.ProfileScopedCredentialStore
import com.nuvio.tv.core.profile.ProtectedProfilePreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Singleton
class StashStore @Inject constructor(@ApplicationContext context: Context) : ProfileScopedCredentialStore {
    private val preferences = ProtectedProfilePreferences(context, "stash_lan", "com.nuvio.tv.stash.v1")
    private val lock = Any()
    private val revision = MutableStateFlow(0L)

    internal fun backupChanges(profileId: Int) = revision.map { exportBackup(profileId) }.distinctUntilChanged()

    internal fun observe(profileId: Int) = backupChanges(profileId).map { raw ->
        raw?.let { Json.decodeFromString<StashConnection>(it) }
    }

    internal suspend fun exportBackup(profileId: Int): String? = withContext(Dispatchers.IO) {
        preferences.read(profileId)
    }

    internal suspend fun save(profileId: Int, connection: StashConnection?) = withContext(Dispatchers.IO) {
        write(profileId, connection?.let { Json.encodeToString(it) })
    }

    internal suspend fun restoreBackup(profileId: Int, expected: String?, saved: String?) = withContext(Dispatchers.IO) {
        synchronized(lock) {
            check(preferences.read(profileId) == expected)
            write(profileId, saved)
        }
    }

    private fun write(profileId: Int, raw: String?) = synchronized(lock) {
        preferences.write(profileId, raw)
        revision.update { it + 1 }
    }

    override fun removeProfile(profileId: Int) = write(profileId, null)

    override fun clearAllProfiles() = synchronized(lock) {
        preferences.clear()
        revision.update { it + 1 }
    }
}
