package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.ExperienceMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

sealed interface ExperienceModeLoad {
    data object Loading : ExperienceModeLoad
    data class Loaded(val mode: ExperienceMode?) : ExperienceModeLoad
}

@Singleton
class ExperienceModeDataStore internal constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager,
    scope: CoroutineScope
) {
    @Inject
    constructor(factory: ProfileDataStoreFactory, profileManager: ProfileManager) :
        this(factory, profileManager, CoroutineScope(SupervisorJob() + Dispatchers.IO))

    companion object {
        const val FEATURE = "experience_settings"
    }

    private val modeKey = stringPreferencesKey("mode")
    private val addonSetupSkippedKey = booleanPreferencesKey("addon_setup_skipped")
    private val essentialChosenKey = booleanPreferencesKey("essential_chosen")

    private fun store(profileId: Int = profileManager.activeProfileId.value) =
        factory.get(profileId, FEATURE)

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> profileFlow(extract: (androidx.datastore.preferences.core.Preferences) -> T): Flow<T> =
        profileManager.activeProfileId.flatMapLatest { pid ->
            factory.get(pid, FEATURE).data.map { prefs -> extract(prefs) }
        }

    val mode: Flow<ExperienceMode?> = profileFlow { prefs ->
        resolveExperienceMode(prefs[modeKey], prefs[essentialChosenKey] == true)
    }

    val modeState: StateFlow<ExperienceModeLoad> = mode
        .map<ExperienceMode?, ExperienceModeLoad> { ExperienceModeLoad.Loaded(it) }
        .stateIn(scope, SharingStarted.Eagerly, ExperienceModeLoad.Loading)

    val addonSetupSkipped: Flow<Boolean> = profileFlow { prefs ->
        prefs[addonSetupSkippedKey] ?: false
    }

    suspend fun setMode(mode: ExperienceMode) {
        store().edit { prefs ->
            prefs[modeKey] = mode.name
            prefs[essentialChosenKey] = mode == ExperienceMode.ESSENTIAL
        }
    }

    suspend fun setAddonSetupSkipped(skipped: Boolean) {
        store().edit { prefs ->
            prefs[addonSetupSkippedKey] = skipped
        }
    }
}

// Everyone starts on Advanced. Essential counts only when picked from Settings, so older
// Essential choices (first-run screen, or synced from another device) read as Advanced.
internal fun resolveExperienceMode(storedMode: String?, essentialChosen: Boolean): ExperienceMode =
    if (storedMode == ExperienceMode.ESSENTIAL.name && essentialChosen) {
        ExperienceMode.ESSENTIAL
    } else {
        ExperienceMode.ADVANCED
    }
