package com.nuvio.tv.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.image.PosterUpdateInterval
import com.nuvio.tv.core.runtime.AppRestarter
import com.nuvio.tv.data.local.DeviceLocalPlayerPreferences
import com.nuvio.tv.data.local.ImagePerformancePreferences
import com.nuvio.tv.data.local.LauncherAccessibilityPreferences
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AdvancedSettingsUiState(
    val fastHorizontalNavigationEnabled: Boolean = false,
    val smoothBringIntoViewEnabled: Boolean = true,
    val composeHighlighterEnabled: Boolean = false,
    val playbackIssueReportsEnabled: Boolean = false,
    val playerStatsHudEnabled: Boolean = false,
    val addonHealthEnabled: Boolean = true,
    val rgb565Enabled: Boolean = true,
    val posterUpdateInterval: PosterUpdateInterval = PosterUpdateInterval.DEFAULT,
    val quietForLaunchersEnabled: Boolean = true,
    val usenet: com.nuvio.tv.core.usenet.UsenetConfiguration = com.nuvio.tv.core.usenet.UsenetConfiguration()
)

sealed class AdvancedSettingsEvent {
    data class SetUsenet(val configuration: com.nuvio.tv.core.usenet.UsenetConfiguration) : AdvancedSettingsEvent()
    data class SetFastHorizontalNavigationEnabled(val enabled: Boolean) : AdvancedSettingsEvent()
    data class SetSmoothBringIntoViewEnabled(val enabled: Boolean) : AdvancedSettingsEvent()
    data class SetComposeHighlighterEnabled(val enabled: Boolean) : AdvancedSettingsEvent()
    data class SetPlaybackIssueReportsEnabled(val enabled: Boolean) : AdvancedSettingsEvent()
    data class SetAddonHealthEnabled(val enabled: Boolean) : AdvancedSettingsEvent()
    data class SetPlayerStatsHudEnabled(val enabled: Boolean) : AdvancedSettingsEvent()
    data class SetRgb565Enabled(val enabled: Boolean) : AdvancedSettingsEvent()
    data class SetPosterUpdateInterval(val interval: PosterUpdateInterval) : AdvancedSettingsEvent()
    data class SetQuietForLaunchersEnabled(val enabled: Boolean) : AdvancedSettingsEvent()
}

@HiltViewModel
class AdvancedSettingsViewModel @Inject constructor(
    private val layoutPreferenceDataStore: LayoutPreferenceDataStore,
    private val playerSettingsDataStore: PlayerSettingsDataStore,
    private val deviceLocalPlayerPreferences: DeviceLocalPlayerPreferences,
    private val imagePerformancePreferences: ImagePerformancePreferences,
    private val launcherAccessibilityPreferences: LauncherAccessibilityPreferences,
    private val appRestarter: AppRestarter,
    private val usenetSettings: dagger.Lazy<com.nuvio.tv.core.usenet.UsenetSettings>
) : ViewModel() {
    private val _uiState = MutableStateFlow(AdvancedSettingsUiState())
    val uiState: StateFlow<AdvancedSettingsUiState> = _uiState.asStateFlow()

    init {
        if (com.nuvio.tv.core.usenet.BuiltInUsenet.available) {
            viewModelScope.launch {
                usenetSettings.get().settings.collectLatest { configuration -> _uiState.update { it.copy(usenet = configuration) } }
            }
        }
        _uiState.update {
            it.copy(
                rgb565Enabled = imagePerformancePreferences.rgb565Enabled,
                posterUpdateInterval = imagePerformancePreferences.posterUpdateInterval,
                quietForLaunchersEnabled = launcherAccessibilityPreferences.quietForLaunchers
            )
        }
        viewModelScope.launch {
            layoutPreferenceDataStore.fastHorizontalNavigationEnabled.collectLatest { enabled ->
                _uiState.update { it.copy(fastHorizontalNavigationEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            layoutPreferenceDataStore.smoothBringIntoViewEnabled.collectLatest { enabled ->
                _uiState.update { it.copy(smoothBringIntoViewEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            layoutPreferenceDataStore.composeHighlighterEnabled.collectLatest { enabled ->
                _uiState.update { it.copy(composeHighlighterEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            playerSettingsDataStore.playerSettings.collectLatest { settings ->
                _uiState.update { it.copy(playbackIssueReportsEnabled = settings.playbackIssueReportsEnabled) }
            }
        }
        viewModelScope.launch {
            layoutPreferenceDataStore.addonHealthEnabled.collectLatest { enabled ->
                _uiState.update { it.copy(addonHealthEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            deviceLocalPlayerPreferences.playerStatsHudEnabled.collectLatest { enabled ->
                _uiState.update { it.copy(playerStatsHudEnabled = enabled) }
            }
        }
    }

    fun onEvent(event: AdvancedSettingsEvent) {
        when (event) {
            is AdvancedSettingsEvent.SetUsenet -> usenetSettings.get().update(event.configuration)
            is AdvancedSettingsEvent.SetFastHorizontalNavigationEnabled -> {
                viewModelScope.launch {
                    layoutPreferenceDataStore.setFastHorizontalNavigationEnabled(event.enabled)
                }
            }
            is AdvancedSettingsEvent.SetSmoothBringIntoViewEnabled -> {
                viewModelScope.launch {
                    layoutPreferenceDataStore.setSmoothBringIntoViewEnabled(event.enabled)
                }
            }
            is AdvancedSettingsEvent.SetComposeHighlighterEnabled -> {
                viewModelScope.launch {
                    layoutPreferenceDataStore.setComposeHighlighterEnabled(event.enabled)
                }
            }
            is AdvancedSettingsEvent.SetPlaybackIssueReportsEnabled -> {
                viewModelScope.launch {
                    playerSettingsDataStore.setPlaybackIssueReportsEnabled(event.enabled)
                }
            }
            is AdvancedSettingsEvent.SetPlayerStatsHudEnabled -> {
                viewModelScope.launch {
                    deviceLocalPlayerPreferences.setPlayerStatsHudEnabled(event.enabled)
                }
            }
            is AdvancedSettingsEvent.SetRgb565Enabled -> {
                if (imagePerformancePreferences.setRgb565Enabled(event.enabled)) {
                    _uiState.update { it.copy(rgb565Enabled = event.enabled) }
                    appRestarter.restart()
                }
            }
            is AdvancedSettingsEvent.SetPosterUpdateInterval -> {
                imagePerformancePreferences.setPosterUpdateInterval(event.interval)
                _uiState.update { it.copy(posterUpdateInterval = event.interval) }
            }
            is AdvancedSettingsEvent.SetQuietForLaunchersEnabled -> {
                launcherAccessibilityPreferences.setQuietForLaunchers(event.enabled)
                _uiState.update { it.copy(quietForLaunchersEnabled = event.enabled) }
            }
            is AdvancedSettingsEvent.SetAddonHealthEnabled -> {
                viewModelScope.launch {
                    layoutPreferenceDataStore.setAddonHealthEnabled(event.enabled)
                }
            }
        }
    }
}
