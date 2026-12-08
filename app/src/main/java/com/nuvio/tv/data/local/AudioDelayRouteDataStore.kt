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
        /** The value to store for the other class before a class change touches the route value, or null to leave it. */
        internal fun otherClassPinMs(otherClassMs: Int?, routeMs: Int?): Int? =
            if (otherClassMs == null) routeMs ?: 0 else null

        private const val FEATURE = "audio_delay_route_preference"
        private const val DELAY_MS = "delay_ms"
    }

    private fun store() = factory.get(profileManager.activeProfileId.value, FEATURE)

    private fun key(routeKey: String) = intPreferencesKey("$DELAY_MS|$routeKey")

    /**
     * With [classKey] the value is also kept for that output class, 0 included. [otherClassKey] takes the route's
     * value from before the change when it has none of its own, so the other class does not follow the change.
     */
    suspend fun saveDelayMs(
        routeKey: String,
        delayMs: Int?,
        classKey: String? = null,
        otherClassKey: String? = null
    ) {
        store().edit { prefs ->
            val key = key(routeKey)
            if (classKey != null) {
                if (otherClassKey != null) {
                    val other = key(otherClassKey)
                    otherClassPinMs(prefs[other], prefs[key])?.let { prefs[other] = it }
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
