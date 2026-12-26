package com.nuvio.tv.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import com.nuvio.tv.R
import com.nuvio.tv.core.profile.UnsentProfile
import com.nuvio.tv.core.profile.UnsentProfiles
import com.nuvio.tv.core.sync.AccountPendingChanges
import com.nuvio.tv.domain.model.UserProfile
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.profileDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "profile_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { ex ->
        android.util.Log.e("ProfileDataStore", "DataStore corrupted: ${ex.message} — resetting to empty")
        emptyPreferences()
    }
)

@Singleton
class ProfileDataStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val moshi: Moshi
) {
    private val dataStore = context.profileDataStore

    private val profilesJsonKey = stringPreferencesKey("profiles_json")
    private val unsentProfilesKey = stringPreferencesKey("profiles_unsent_json")
    private val activeProfileIdKey = intPreferencesKey("active_profile_id")
    private val hasEverSelectedProfileKey = booleanPreferencesKey("profile_has_ever_selected")
    private val activeProfileUnpickedKey = booleanPreferencesKey("active_profile_unpicked")
    private val rememberLastProfileEnabledKey = booleanPreferencesKey("remember_last_profile_enabled")
    private val confirmExitEnabledKey = booleanPreferencesKey("confirm_exit_enabled")
    private val startupSplashEnabledKey = booleanPreferencesKey("startup_splash_enabled")

    private val unsentListType = Types.newParameterizedType(List::class.java, UnsentProfileJson::class.java)
    private val profileListType = Types.newParameterizedType(List::class.java, ProfileJson::class.java)

    val profilesList: Flow<List<UserProfile>> = dataStore.data.map { prefs ->
        val json = prefs[profilesJsonKey]
        if (json != null) {
            parseProfiles(json)
        } else {
            listOf(defaultPrimaryProfile())
        }
    }

    val activeProfileId: Flow<Int> = dataStore.data.map { prefs ->
        prefs[activeProfileIdKey] ?: 1
    }

    val hasEverSelectedProfile: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[hasEverSelectedProfileKey] ?: false
    }

    /**
     * True after the profile in use was removed and the main one took its place, or after it got a PIN on another
     * device: nobody picked it knowing the PIN, so the profile page has to ask. Until the next pick, across restarts too.
     */
    val activeProfileUnpicked: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[activeProfileUnpickedKey] ?: false
    }

    val rememberLastProfileEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[rememberLastProfileEnabledKey] ?: false
    }

    val confirmExitEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[confirmExitEnabledKey] ?: false
    }

    val startupSplashEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[startupSplashEnabledKey] ?: true
    }

    suspend fun setActiveProfile(id: Int) {
        dataStore.edit { prefs ->
            prefs[activeProfileIdKey] = id
            prefs[hasEverSelectedProfileKey] = true
            prefs.remove(activeProfileUnpickedKey)
        }
    }

    suspend fun markActiveProfileUnpicked() {
        dataStore.edit { prefs -> prefs[activeProfileUnpickedKey] = true }
    }

    /** The only way the active profile changes without a pick. */
    private fun fallBackToMain(prefs: MutablePreferences) {
        prefs[activeProfileIdKey] = 1
        prefs[activeProfileUnpickedKey] = true
    }

    suspend fun setRememberLastProfileEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[rememberLastProfileEnabledKey] = enabled
        }
    }

    suspend fun setConfirmExitEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[confirmExitEnabledKey] = enabled
        }
    }

    suspend fun setStartupSplashEnabled(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[startupSplashEnabledKey] = enabled
        }
    }

    suspend fun upsertProfile(profile: UserProfile) {
        dataStore.edit { prefs ->
            val current = parseProfiles(prefs[profilesJsonKey]).toMutableList()
            val index = current.indexOfFirst { it.id == profile.id }
            markUnsent(prefs, profile.id, before = current.getOrNull(index), after = profile)
            if (index >= 0) {
                current[index] = profile
            } else {
                current.add(profile)
            }
            prefs[profilesJsonKey] = serializeProfiles(current)
        }
    }

    suspend fun deleteProfile(id: Int) {
        if (id == 1) return
        dataStore.edit { prefs ->
            val current = parseProfiles(prefs[profilesJsonKey]).toMutableList()
            markUnsent(prefs, id, before = current.firstOrNull { it.id == id }, after = null)
            current.removeAll { it.id == id }
            prefs[profilesJsonKey] = serializeProfiles(current)
            if ((prefs[activeProfileIdKey] ?: 1) == id) {
                fallBackToMain(prefs)
            }
        }
    }

    /** Written together with the list, so a change is never saved without its mark. */
    private fun markUnsent(prefs: MutablePreferences, id: Int, before: UserProfile?, after: UserProfile?) {
        val owner = AccountPendingChanges.lastAccount(context)
        writeUnsent(prefs, UnsentProfiles.marked(readUnsent(prefs), owner, id, before, after))
    }

    /** This box's list and the changes in it that the account [owner] does not have yet. */
    internal suspend fun profilesWithUnsent(owner: String): Pair<List<UserProfile>, List<UnsentProfile>> {
        val prefs = dataStore.data.first()
        return parseProfiles(prefs[profilesJsonKey]) to readUnsent(prefs).filter { it.owner == owner }
    }

    /** The account [owner] now has the list [sent], with this box's own entry for each of [ours]. */
    internal suspend fun markSent(owner: String, sent: List<UserProfile>, ours: Set<Int>) {
        dataStore.edit { prefs ->
            val unsent = readUnsent(prefs)
            if (unsent.isEmpty()) return@edit
            writeUnsent(prefs, UnsentProfiles.afterSending(unsent, owner, sent, ours, parseProfiles(prefs[profilesJsonKey])))
        }
    }

    /** The account no longer has a deleted profile's data, so it is not removed again from a new profile's number. */
    internal suspend fun markAccountDataRemoved(id: Int) {
        dataStore.edit { prefs ->
            val unsent = readUnsent(prefs)
            if (unsent.none { it.id == id && it.dataLeft }) return@edit
            writeUnsent(prefs, unsent.map { if (it.id == id) it.copy(dataLeft = false) else it })
        }
    }

    private fun readUnsent(prefs: Preferences): List<UnsentProfile> {
        val json = prefs[unsentProfilesKey] ?: return emptyList()
        return runCatching { moshi.adapter<List<UnsentProfileJson>>(unsentListType).fromJson(json) }.getOrNull()
            .orEmpty().map { UnsentProfile(it.id, it.owner, it.base?.toDomain(), it.entry?.toDomain(), it.deleted, it.dataLeft) }
    }

    private fun writeUnsent(prefs: MutablePreferences, unsent: List<UnsentProfile>) {
        if (unsent.isEmpty()) {
            prefs.remove(unsentProfilesKey)
        } else {
            prefs[unsentProfilesKey] = moshi.adapter<List<UnsentProfileJson>>(unsentListType).toJson(
                unsent.map {
                    UnsentProfileJson(
                        id = it.id,
                        owner = it.owner,
                        base = it.base?.let(ProfileJson::fromDomain),
                        entry = it.entry?.let(ProfileJson::fromDomain),
                        deleted = it.deleted,
                        dataLeft = it.dataLeft
                    )
                }
            )
        }
    }

    suspend fun replaceAllProfiles(profiles: List<UserProfile>) {
        replaceAllProfilesIfCurrent(profiles) { true }
    }

    /** Guard a remote owner's metadata at the queued edit, preserving the
     * ordinary replacement API. The predicate must be side-effect free. This
     * does not serialize all authentication/profile lifecycle transactions. */
    internal suspend fun replaceAllProfilesIfCurrent(
        profiles: List<UserProfile>,
        isCurrent: () -> Boolean
    ): Boolean {
        var replaced = false
        dataStore.edit { prefs ->
            if (!isCurrent()) return@edit
            val normalizedProfiles = normalizeProfiles(profiles)
            val serialized = serializeProfiles(normalizedProfiles)
            if (!isCurrent()) return@edit
            prefs[profilesJsonKey] = serialized
            val activeId = prefs[activeProfileIdKey] ?: 1
            if (normalizedProfiles.none { it.id == activeId }) {
                fallBackToMain(prefs)
            }
            replaced = true
        }
        return replaced
    }

    suspend fun clearAll() {
        dataStore.edit { prefs ->
            prefs.clear()
        }
    }

    private fun defaultPrimaryProfile() = UserProfile(
        id = 1,
        name = context.getString(R.string.profile_default_name, 1),
        avatarColorHex = "#1E88E5"
    )

    private fun parseProfiles(json: String?): List<UserProfile> {
        if (json.isNullOrBlank()) return listOf(defaultPrimaryProfile())
        return try {
            val adapter = moshi.adapter<List<ProfileJson>>(profileListType)
            val parsed = adapter.fromJson(json) ?: return listOf(defaultPrimaryProfile())
            normalizeProfiles(parsed.map { it.toDomain() })
        } catch (e: Exception) {
            listOf(defaultPrimaryProfile())
        }
    }

    private fun normalizeProfiles(profiles: List<UserProfile>): List<UserProfile> {
        val nonEmpty = profiles.ifEmpty { listOf(defaultPrimaryProfile()) }
        if (nonEmpty.any { it.id == 1 }) return nonEmpty
        return listOf(defaultPrimaryProfile()) + nonEmpty
    }

    private fun serializeProfiles(profiles: List<UserProfile>): String {
        val adapter = moshi.adapter<List<ProfileJson>>(profileListType)
        return adapter.toJson(profiles.map { ProfileJson.fromDomain(it) })
    }
}

@com.squareup.moshi.JsonClass(generateAdapter = true)
internal data class ProfileJson(
    val id: Int,
    val name: String,
    val avatarColorHex: String,
    val usesPrimaryAddons: Boolean = false,
    val usesPrimaryPlugins: Boolean = false,
    val avatarId: String? = null,
    val avatarUrl: String? = null,
    val profileBackgroundId: String? = null,
    val profileBackgroundUrl: String? = null
) {
    fun toDomain() = UserProfile(
        id = id,
        name = name,
        avatarColorHex = avatarColorHex,
        usesPrimaryAddons = usesPrimaryAddons,
        usesPrimaryPlugins = usesPrimaryPlugins,
        avatarId = avatarId,
        avatarUrl = avatarUrl,
        profileBackgroundId = profileBackgroundId,
        profileBackgroundUrl = profileBackgroundUrl
    )

    companion object {
        fun fromDomain(profile: UserProfile) = ProfileJson(
            id = profile.id,
            name = profile.name,
            avatarColorHex = profile.avatarColorHex,
            usesPrimaryAddons = profile.usesPrimaryAddons,
            usesPrimaryPlugins = profile.usesPrimaryPlugins,
            avatarId = profile.avatarId,
            avatarUrl = profile.avatarUrl,
            profileBackgroundId = profile.profileBackgroundId,
            profileBackgroundUrl = profile.profileBackgroundUrl
        )
    }
}

@com.squareup.moshi.JsonClass(generateAdapter = true)
internal data class UnsentProfileJson(
    val id: Int,
    val owner: String,
    val base: ProfileJson? = null,
    val entry: ProfileJson? = null,
    val deleted: Boolean = false,
    val dataLeft: Boolean = false
)

internal fun Context.backupProfilesStore(): DataStore<Preferences> = profileDataStore
