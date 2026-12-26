package com.nuvio.tv.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.authSessionNoticeDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "auth_session_notice_store",
    corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler { androidx.datastore.preferences.core.emptyPreferences() }
)

internal fun isKeptDataOfAnotherAccount(keptOwner: String?, userId: String): Boolean =
    keptOwner != null && keptOwner != userId

enum class StartupAuthNotice {
    NUVIO,
    TRAKT,
    TRAKT_RESTORED,
    TRAKT_APP_CHANGED;

    /** How long Home shows the notice; the ones that ask the viewer to do something stay longer. */
    val shownForMs: Long get() = if (this == TRAKT_RESTORED || this == TRAKT_APP_CHANGED) 8_000L else 3_200L
}

@Singleton
class AuthSessionNoticeDataStore @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val hadNuvioAuthKey = booleanPreferencesKey("had_nuvio_auth")
    private val nuvioExplicitLogoutKey = booleanPreferencesKey("nuvio_explicit_logout")
    private val pendingNuvioNoticeKey = booleanPreferencesKey("pending_nuvio_notice")
    private val lastNuvioUserKey = stringPreferencesKey("last_nuvio_user")
    private val keptDataUserKey = stringPreferencesKey("kept_data_user")

    private val hadTraktAuthKey = booleanPreferencesKey("had_trakt_auth")
    private val traktExplicitLogoutKey = booleanPreferencesKey("trakt_explicit_logout")
    private val pendingTraktNoticeKey = booleanPreferencesKey("pending_trakt_notice")
    private val pendingTraktRestoredNoticeKey = booleanPreferencesKey("pending_trakt_restored_notice")
    private val pendingTraktAppNoticeKey = booleanPreferencesKey("pending_trakt_app_notice")

    val pendingNotice: Flow<StartupAuthNotice?> = context.authSessionNoticeDataStore.data.map { preferences ->
        when {
            preferences[pendingNuvioNoticeKey] == true -> StartupAuthNotice.NUVIO
            preferences[pendingTraktNoticeKey] == true -> StartupAuthNotice.TRAKT
            preferences[pendingTraktRestoredNoticeKey] == true -> StartupAuthNotice.TRAKT_RESTORED
            preferences[pendingTraktAppNoticeKey] == true -> StartupAuthNotice.TRAKT_APP_CHANGED
            else -> null
        }
    }

    suspend fun markNuvioAuthenticated(userId: String) {
        context.authSessionNoticeDataStore.edit { preferences ->
            preferences[hadNuvioAuthKey] = true
            preferences[nuvioExplicitLogoutKey] = false
            preferences[pendingNuvioNoticeKey] = false
            preferences[lastNuvioUserKey] = userId
            preferences.remove(keptDataUserKey)
        }
    }

    /** The box kept its data through an unexpected sign-out; remember whose it is. */
    suspend fun markDataKeptForLastAccount() {
        context.authSessionNoticeDataStore.edit { preferences ->
            val owner = preferences[lastNuvioUserKey]
            if (owner != null) preferences[keptDataUserKey] = owner else preferences.remove(keptDataUserKey)
        }
    }

    /** The account signed in on this box, while no sign-out has happened since. */
    suspend fun signedInUser(): String? = context.authSessionNoticeDataStore.data.first().let { preferences ->
        preferences[lastNuvioUserKey]?.takeIf { preferences[hadNuvioAuthKey] == true }
    }

    /** The account whose data is on this box, also after a sign-out that kept it. */
    suspend fun dataOwner(): String? = context.authSessionNoticeDataStore.data.first().let { preferences ->
        preferences[keptDataUserKey] ?: preferences[lastNuvioUserKey]
    }

    /** True when the data kept on the box belongs to someone other than [userId]. */
    suspend fun keptDataBelongsToAnotherAccount(userId: String): Boolean =
        isKeptDataOfAnotherAccount(context.authSessionNoticeDataStore.data.first()[keptDataUserKey], userId)

    suspend fun markNuvioExplicitLogout(keepDataOwner: Boolean = false) {
        context.authSessionNoticeDataStore.edit { preferences ->
            preferences[hadNuvioAuthKey] = false
            preferences[nuvioExplicitLogoutKey] = true
            preferences[pendingNuvioNoticeKey] = false
            if (!keepDataOwner) preferences.remove(keptDataUserKey)
        }
    }

    suspend fun markUnexpectedNuvioLogoutIfNeeded(): Boolean {
        var marked = false
        context.authSessionNoticeDataStore.edit { preferences ->
            val hadAuth = preferences[hadNuvioAuthKey] == true
            val explicitLogout = preferences[nuvioExplicitLogoutKey] == true
            if (hadAuth && !explicitLogout) {
                preferences[pendingNuvioNoticeKey] = true
                marked = true
            }
            preferences[hadNuvioAuthKey] = false
            preferences[nuvioExplicitLogoutKey] = false
        }
        return marked
    }

    suspend fun markTraktAuthenticated() {
        context.authSessionNoticeDataStore.edit { preferences ->
            preferences[hadTraktAuthKey] = true
            preferences[traktExplicitLogoutKey] = false
            preferences[pendingTraktNoticeKey] = false
        }
    }

    suspend fun markTraktExplicitLogout() {
        context.authSessionNoticeDataStore.edit { preferences ->
            preferences[hadTraktAuthKey] = false
            preferences[traktExplicitLogoutKey] = true
            preferences[pendingTraktNoticeKey] = false
        }
    }

    suspend fun markUnexpectedTraktLogoutIfNeeded(): Boolean {
        var marked = false
        context.authSessionNoticeDataStore.edit { preferences ->
            val hadAuth = preferences[hadTraktAuthKey] == true
            val explicitLogout = preferences[traktExplicitLogoutKey] == true
            if (hadAuth && !explicitLogout) {
                preferences[pendingTraktNoticeKey] = true
                marked = true
            }
            preferences[hadTraktAuthKey] = false
            preferences[traktExplicitLogoutKey] = false
        }
        return marked
    }

    suspend fun markTraktReconnectRequired() {
        context.authSessionNoticeDataStore.edit { preferences ->
            preferences[pendingTraktNoticeKey] = true
            preferences[hadTraktAuthKey] = false
            preferences[traktExplicitLogoutKey] = false
        }
    }

    /** Trakt no longer accepts the app a sign-in was made with. */
    suspend fun markTraktAppChanged() {
        context.authSessionNoticeDataStore.edit { preferences ->
            preferences[pendingTraktAppNoticeKey] = true
            preferences[pendingTraktNoticeKey] = false
        }
    }

    /** A backup from another box was restored without its Trakt sign-in. */
    suspend fun markTraktLeftOutOnRestore() {
        context.authSessionNoticeDataStore.edit { preferences ->
            preferences[pendingTraktRestoredNoticeKey] = true
        }
    }

    suspend fun consumeNotice(notice: StartupAuthNotice) {
        context.authSessionNoticeDataStore.edit { preferences ->
            when (notice) {
                StartupAuthNotice.NUVIO -> preferences[pendingNuvioNoticeKey] = false
                StartupAuthNotice.TRAKT -> preferences[pendingTraktNoticeKey] = false
                StartupAuthNotice.TRAKT_RESTORED -> preferences[pendingTraktRestoredNoticeKey] = false
                StartupAuthNotice.TRAKT_APP_CHANGED -> preferences[pendingTraktAppNoticeKey] = false
            }
        }
    }
}
