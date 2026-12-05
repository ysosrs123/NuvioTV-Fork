package com.nuvio.tv.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.atmosphere.AtmosphereClock
import com.nuvio.tv.core.atmosphere.AtmosphereTryOut
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.data.local.AtmosphereDataStore
import com.nuvio.tv.domain.model.AtmosphereAmount
import com.nuvio.tv.domain.model.AtmosphereMode
import com.nuvio.tv.domain.model.AtmosphereSettings
import com.nuvio.tv.domain.model.AtmosphereTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import javax.inject.Inject

@HiltViewModel
class AtmosphereSettingsViewModel @Inject constructor(
    private val dataStore: AtmosphereDataStore,
    private val tryOut: AtmosphereTryOut,
    profileManager: ProfileManager
) : ViewModel() {

    val profileName: StateFlow<String> = combine(profileManager.profiles, profileManager.activeProfileId) { profiles, id ->
        profiles.firstOrNull { it.id == id }?.name.orEmpty()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), profileManager.activeProfile?.name.orEmpty())

    val pretendedMinutes: StateFlow<Long> get() = AtmosphereClock.shiftMinutes

    fun tryOnHome(theme: AtmosphereTheme) = tryOut.start(theme)

    fun takeTriedTheme(): AtmosphereTheme? = tryOut.takeRowToFocus()

    val triedThemeWaiting: Boolean get() = tryOut.rowWaiting

    val keyPresses: Int get() = tryOut.keyPresses

    val heldRowReturning: StateFlow<Boolean> get() = tryOut.focusReturning

    fun focusReturnDone() = tryOut.focusReturnDone()

    fun pretendDate(moment: LocalDateTime?) = AtmosphereClock.pretend(moment)

    /** Null until the store has answered; the page then starts from what the app has already read. */
    val settings: StateFlow<AtmosphereSettings?> =
        dataStore.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setMode(mode: AtmosphereMode) { viewModelScope.launch { dataStore.setMode(mode) } }
    /** Picking a theme keeps it on all the time; from Off or On special days the same press switches to Always. */
    fun chooseTheme(theme: AtmosphereTheme, turnOnAlways: Boolean) {
        viewModelScope.launch {
            dataStore.setAlwaysTheme(theme)
            if (turnOnAlways) dataStore.setMode(AtmosphereMode.ALWAYS)
        }
    }
    fun setSpecialDayEnabled(theme: AtmosphereTheme, enabled: Boolean) {
        viewModelScope.launch { dataStore.setSpecialDayEnabled(theme, enabled) }
    }
    fun setAmount(amount: AtmosphereAmount) { viewModelScope.launch { dataStore.setAmount(amount) } }
    fun setOpeningSound(enabled: Boolean) { viewModelScope.launch { dataStore.setOpeningSound(enabled) } }
    fun setMomentSounds(enabled: Boolean) { viewModelScope.launch { dataStore.setMomentSounds(enabled) } }
    fun setBackgroundSound(enabled: Boolean) { viewModelScope.launch { dataStore.setBackgroundSound(enabled) } }
    fun setLessFlashing(enabled: Boolean) { viewModelScope.launch { dataStore.setLessFlashing(enabled) } }
    fun setAvatarDecorations(enabled: Boolean) { viewModelScope.launch { dataStore.setAvatarDecorations(enabled) } }
    fun setGreeting(enabled: Boolean) { viewModelScope.launch { dataStore.setGreeting(enabled) } }
}
