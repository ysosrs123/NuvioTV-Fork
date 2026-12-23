package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AudioDelayRouteDataStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    companion object {
        /** The value to store for another class before a class change touches the route value, or null to leave it. */
        internal fun otherClassPinMs(otherClassMs: Int?, sharedMs: Int?, routeMs: Int?): Int? =
            if (otherClassMs == null) sharedMs ?: routeMs ?: 0 else null

        private const val FEATURE = "audio_delay_route_preference"
        private const val DELAY_MS = "delay_ms"
    }

    private fun store() = factory.get(profileManager.activeProfileId.value, FEATURE)

    private fun key(routeKey: String) = intPreferencesKey("$DELAY_MS|$routeKey")

    /**
     * With [classKey] the value is also kept for that output class, 0 included. Each of [otherClassKeys] without a
     * value of its own takes the one it used until now, so it does not follow the change: from the older key it maps
     * to, if that has one, else the route's.
     */
    suspend fun saveDelayMs(
        routeKey: String,
        delayMs: Int?,
        classKey: String? = null,
        otherClassKeys: Map<String, String?> = emptyMap()
    ) {
        store().edit { prefs ->
            val key = key(routeKey)
            if (classKey != null) {
                otherClassKeys.forEach { (otherClassKey, sharedKey) ->
                    val other = key(otherClassKey)
                    otherClassPinMs(prefs[other], sharedKey?.let { prefs[key(it)] }, prefs[key])?.let { prefs[other] = it }
                }
                prefs[key(classKey)] = delayMs ?: 0
            }
            if (delayMs != null && delayMs != 0) {
                prefs[key] = delayMs
            } else {
                prefs.remove(key)
            }
        }
    }

    suspend fun loadDelayMs(routeKey: String): Int? {
        return store().data.first()[key(routeKey)]
    }
}
