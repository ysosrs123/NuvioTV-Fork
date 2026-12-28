package com.nuvio.tv.core.gemini

import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.livetv.sports.SportsGeminiCredentials
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** The protected store keeps its original name and backup identity for existing Sports keys. */
@Singleton
class AiAccount @Inject constructor(private val credentials: SportsGeminiCredentials, private val profiles: ProfileManager) {
    internal val revisions get() = credentials.changes
    internal fun key(profile: Int) = credentials.current(profile)
    internal fun provider(profile: Int) = credentials.selected(profile)
    internal fun hasKey(profile: Int, provider: AiProvider) = credentials.hasKey(profile, provider)
    fun configured(): Boolean = runCatching { key(activeProfile.value) != null }.getOrDefault(false)
    internal val activeProfile get() = profiles.activeProfileId
    internal suspend fun configure(profile: Int, provider: AiProvider, key: String?, remove: Boolean = false) {
        withContext(Dispatchers.IO) {
            require(activeProfile.value == profile)
            credentials.configure(profile, provider, key, remove)
        }
    }
}
