package com.nuvio.tv.data.repository

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.domain.model.Addon
import okio.ByteString.Companion.encodeUtf8
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import java.io.IOException

/** Add-ons may be shared with the primary profile. Consent to send a viewer's history is personal. */
@Singleton
class TrackingAddonPermissions @Inject constructor(
    private val stores: ProfileDataStoreFactory,
    private val profiles: ProfileManager
) {
    fun activeProfile() = profiles.activeProfileId.value

    private fun store(profileId: Int) = stores.get(profileId, "tracking_addon_permissions")
    private val permissions = stringSetPreferencesKey("allowed_resources")

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val activeGrants = profiles.activeProfileId.flatMapLatest { id ->
        store(id).data.map { it[permissions].orEmpty() }.onStart { emit(emptySet()) }
            .catch { if (it is IOException) emit(emptySet()) else throw it }
    }

    suspend fun grant(profileId: Int, addon: Addon) {
        if (activeProfile() != profileId) return
        val keys = addon.resources.map { it.name }.filter { it == ADDON_PLAYER_RESOURCE || it == ADDON_LIBRARY_RESOURCE }
            .map { trackingPermissionKey(addon, it) }
        store(profileId).edit { prefs ->
            if (activeProfile() == profileId) prefs[permissions] = prefs[permissions].orEmpty() + keys
        }
    }

    suspend fun grantedKeys(profileId: Int): Set<String> = try {
        if (activeProfile() == profileId) store(profileId).data.first()[permissions].orEmpty() else emptySet()
    } catch (_: IOException) {
        emptySet()
    }

    suspend fun revoke(profileId: Int, baseUrl: String) {
        val prefix = trackingEndpointHash(baseUrl) + ":"
        store(profileId).edit { prefs -> prefs[permissions] = prefs[permissions].orEmpty().filterNot { it.startsWith(prefix) }.toSet() }
    }
}

internal fun trackingPermissionKey(addon: Addon, resource: String) =
    "${trackingEndpointHash(addon.baseUrl)}:${addon.id.encodeUtf8().sha256().hex()}:$resource"

internal fun Addon.hasTrackingConsent(grants: Set<String>): Boolean = resources.any {
    grants.isNotEmpty() && (it.name == ADDON_PLAYER_RESOURCE || it.name == ADDON_LIBRARY_RESOURCE) &&
        trackingPermissionKey(this, it.name) in grants
}

private fun trackingEndpointHash(baseUrl: String): String = trackingConsentEndpoint(baseUrl).encodeUtf8().sha256().hex()

/** URL paths and configuration tokens are case-sensitive. */
internal fun trackingConsentEndpoint(url: String): String {
    val endpoint = url.trim()
    val path = endpoint.substringBefore('?').trimEnd('/').removeSuffix("/manifest.json").trimEnd('/')
    return path + endpoint.substringAfter('?', "").let { if ('?' in endpoint) "?$it" else "" }
}
