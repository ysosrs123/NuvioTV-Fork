package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.remote.dto.trakt.TraktDeviceCodeResponseDto
import com.nuvio.tv.data.remote.dto.trakt.TraktTokenResponseDto
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private const val TRAKT_LEGACY_FORCED_TOKEN_LIFETIME_SECONDS = 86_400
private const val TRAKT_DOCUMENTED_TOKEN_LIFETIME_SECONDS = 604_800

// TRAKT_ACCESS_TOKEN_MAX_LIFETIME_SECONDS is only a fallback for an absent or
// non-positive expires_in. The server-provided lifetime is otherwise trusted
// as-is: clamping below the real expiry forces premature refresh attempts.
internal fun normalizeTraktTokenLifetimeSeconds(expiresIn: Int): Int {
    return if (expiresIn == TRAKT_LEGACY_FORCED_TOKEN_LIFETIME_SECONDS) {
        TRAKT_DOCUMENTED_TOKEN_LIFETIME_SECONDS
    } else {
        expiresIn
    }
}

data class TraktAuthState(
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val tokenType: String? = null,
    val createdAt: Long? = null,
    val expiresIn: Int? = null,
    val username: String? = null,
    val userSlug: String? = null,
    val deviceCode: String? = null,
    val userCode: String? = null,
    val verificationUrl: String? = null,
    val expiresAt: Long? = null,
    val pollInterval: Int? = null,
    /** The profile this was read for, so a renewed sign-in goes back to it after a profile switch. */
    val profileId: Int? = null,
    /** The Trakt app this sign-in was made with; null when it is older than this note. */
    val clientId: String? = null,
    val deviceClientId: String? = null,
    /** Trakt refuses the app of this sign-in, and the viewer has been told. */
    val appRefused: Boolean = false,
    /** Whose older sign-in Trakt ended, until somebody signs in again. */
    val endedAccount: String? = null
) {
    val isAuthenticated: Boolean
        get() = !accessToken.isNullOrBlank() && !refreshToken.isNullOrBlank()
}

@Singleton
@OptIn(ExperimentalCoroutinesApi::class)
class TraktAuthDataStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    companion object {
        private const val FEATURE = "trakt_auth_store"
    }

    private val accessTokenKey = stringPreferencesKey("access_token")
    private val refreshTokenKey = stringPreferencesKey("refresh_token")
    private val tokenTypeKey = stringPreferencesKey("token_type")
    private val createdAtKey = longPreferencesKey("created_at")
    private val expiresInKey = intPreferencesKey("expires_in")

    private val clientIdKey = stringPreferencesKey("client_id")
    private val appRefusedKey = booleanPreferencesKey("app_refused")
    private val endedAccountKey = stringPreferencesKey("ended_account")

    private val usernameKey = stringPreferencesKey("username")
    private val userSlugKey = stringPreferencesKey("user_slug")

    private val deviceClientIdKey = stringPreferencesKey("device_client_id")
    private val deviceCodeKey = stringPreferencesKey("device_code")
    private val userCodeKey = stringPreferencesKey("user_code")
    private val verificationUrlKey = stringPreferencesKey("verification_url")
    private val expiresAtKey = longPreferencesKey("expires_at")
    private val pollIntervalKey = intPreferencesKey("poll_interval")

    private fun store(profileId: Int = profileManager.activeProfileId.value) =
        factory.get(profileId, FEATURE)

    val state: Flow<TraktAuthState> = profileManager.activeProfileId.flatMapLatest { profileId ->
        store(profileId).data.map { preferences ->
            TraktAuthState(
                accessToken = preferences[accessTokenKey],
                refreshToken = preferences[refreshTokenKey],
                tokenType = preferences[tokenTypeKey],
                createdAt = preferences[createdAtKey],
                expiresIn = preferences[expiresInKey]?.let(::normalizeTraktTokenLifetimeSeconds),
                username = preferences[usernameKey],
                userSlug = preferences[userSlugKey],
                deviceCode = preferences[deviceCodeKey],
                userCode = preferences[userCodeKey],
                verificationUrl = preferences[verificationUrlKey],
                expiresAt = preferences[expiresAtKey],
                pollInterval = preferences[pollIntervalKey],
                clientId = preferences[clientIdKey],
                deviceClientId = preferences[deviceClientIdKey],
                appRefused = preferences[appRefusedKey] == true,
                endedAccount = preferences[endedAccountKey]
            )
        }
    }

    val isAuthenticated: Flow<Boolean> = state.map { it.isAuthenticated }

    val isEffectivelyAuthenticated: Flow<Boolean> = isAuthenticated

    suspend fun getCurrentState(): TraktAuthState {
        return getCurrentState(profileManager.activeProfileId.value)
    }

    suspend fun getCurrentState(profileId: Int): TraktAuthState {
        val prefs = store(profileId).data.first()
        return TraktAuthState(
            accessToken = prefs[accessTokenKey],
            refreshToken = prefs[refreshTokenKey],
            tokenType = prefs[tokenTypeKey],
            createdAt = prefs[createdAtKey],
            expiresIn = prefs[expiresInKey]?.let(::normalizeTraktTokenLifetimeSeconds),
            username = prefs[usernameKey],
            userSlug = prefs[userSlugKey],
            deviceCode = prefs[deviceCodeKey],
            userCode = prefs[userCodeKey],
            verificationUrl = prefs[verificationUrlKey],
            expiresAt = prefs[expiresAtKey],
            pollInterval = prefs[pollIntervalKey],
            profileId = profileId,
            clientId = prefs[clientIdKey],
            deviceClientId = prefs[deviceClientIdKey],
            appRefused = prefs[appRefusedKey] == true,
            endedAccount = prefs[endedAccountKey]
        )
    }

    suspend fun saveToken(token: TraktTokenResponseDto, profileId: Int?, clientId: String) {
        store(profileId ?: profileManager.activeProfileId.value).edit { writeToken(it, token, clientId) }
    }

    /** A sign-in the viewer just made. Nothing of the one it may replace is left, its account name included. */
    suspend fun startSignIn(token: TraktTokenResponseDto, profileId: Int?, clientId: String) {
        store(profileId ?: profileManager.activeProfileId.value).edit { preferences ->
            clearSignIn(preferences)
            writeToken(preferences, token, clientId)
        }
    }

    suspend fun saveUser(username: String?, userSlug: String?) {
        store().edit { preferences ->
            if (username.isNullOrBlank()) {
                preferences.remove(usernameKey)
            } else {
                preferences[usernameKey] = username
            }
            if (userSlug.isNullOrBlank()) {
                preferences.remove(userSlugKey)
            } else {
                preferences[userSlugKey] = userSlug
            }
        }
    }

    suspend fun saveDeviceFlow(data: TraktDeviceCodeResponseDto, clientId: String) {
        val now = System.currentTimeMillis()
        store().edit { preferences ->
            preferences[deviceCodeKey] = data.deviceCode
            preferences[userCodeKey] = data.userCode
            preferences[verificationUrlKey] = data.verificationUrl
            preferences[expiresAtKey] = now + (data.expiresIn * 1000L)
            preferences[pollIntervalKey] = data.interval
            preferences[deviceClientIdKey] = clientId
        }
    }

    suspend fun updatePollInterval(seconds: Int) {
        store().edit { preferences ->
            preferences[pollIntervalKey] = seconds
        }
    }

    suspend fun clearDeviceFlow() {
        store().edit { preferences ->
            preferences.remove(deviceCodeKey)
            preferences.remove(userCodeKey)
            preferences.remove(verificationUrlKey)
            preferences.remove(expiresAtKey)
            preferences.remove(pollIntervalKey)
            preferences.remove(deviceClientIdKey)
        }
    }

    /** Returns true the first time, so the viewer hears about it once. With [token], only while that is still the sign-in. */
    suspend fun setAppRefused(refused: Boolean, profileId: Int?, token: String? = null): Boolean {
        var changed = false
        store(profileId ?: profileManager.activeProfileId.value).edit { preferences ->
            changed = false
            if (token != null && preferences[accessTokenKey] != token) return@edit
            changed = (preferences[appRefusedKey] == true) != refused
            if (refused) preferences[appRefusedKey] = true else preferences.remove(appRefusedKey)
        }
        return changed
    }

    /** Ends a sign-in but keeps whose it was, so what still waits for that account can go out after a new sign-in. */
    suspend fun endKeepingAccount(profileId: Int?) {
        store(profileId ?: profileManager.activeProfileId.value).edit { preferences ->
            val account = preferences[userSlugKey]?.takeIf { it.isNotBlank() } ?: preferences[usernameKey]?.takeIf { it.isNotBlank() }
            clearSignIn(preferences)
            if (account != null) preferences[endedAccountKey] = account
        }
    }

    suspend fun clearAuth(profileId: Int? = null) {
        store(profileId ?: profileManager.activeProfileId.value).edit { clearSignIn(it) }
    }

    private fun writeToken(preferences: MutablePreferences, token: TraktTokenResponseDto, clientId: String) {
        preferences[accessTokenKey] = token.accessToken
        preferences[refreshTokenKey] = token.refreshToken
        preferences[tokenTypeKey] = token.tokenType
        preferences[createdAtKey] = token.createdAt
        preferences[expiresInKey] = normalizeTraktTokenLifetimeSeconds(token.expiresIn)
        preferences[clientIdKey] = clientId
    }

    private fun clearSignIn(preferences: MutablePreferences) {
        preferences.remove(accessTokenKey)
        preferences.remove(refreshTokenKey)
        preferences.remove(tokenTypeKey)
        preferences.remove(createdAtKey)
        preferences.remove(expiresInKey)
        preferences.remove(clientIdKey)
        preferences.remove(appRefusedKey)
        preferences.remove(endedAccountKey)
        preferences.remove(usernameKey)
        preferences.remove(userSlugKey)
        preferences.remove(deviceCodeKey)
        preferences.remove(userCodeKey)
        preferences.remove(verificationUrlKey)
        preferences.remove(expiresAtKey)
        preferences.remove(pollIntervalKey)
        preferences.remove(deviceClientIdKey)
    }
}
