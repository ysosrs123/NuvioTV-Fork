package com.nuvio.tv.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.build.AppFeaturePolicy
import com.nuvio.tv.data.local.SupportNuvioDataStore
import com.nuvio.tv.data.local.ThemeDataStore
import com.nuvio.tv.data.repository.MemberAccessRepository
import com.nuvio.tv.domain.model.AppFont
import com.nuvio.tv.domain.model.AppIconChoice
import com.nuvio.tv.domain.model.AppTheme
import com.nuvio.tv.domain.model.CosmeticEntitlements
import com.nuvio.tv.domain.model.CustomThemeColors
import com.nuvio.tv.domain.model.SettingsUiStyle
import com.nuvio.tv.domain.model.canUseAppIcon
import com.nuvio.tv.domain.model.availableAppThemes
import com.nuvio.tv.domain.model.lockedSupporterThemes
import com.nuvio.tv.domain.model.resolveAppTheme
import com.nuvio.tv.domain.model.resolveCustomThemeColors
import com.nuvio.tv.launcher.AppIconManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ThemeSettingsUiState(
    val themesLoaded: Boolean = false,
    val selectedTheme: AppTheme = AppTheme.SILVER,
    val customThemeColors: CustomThemeColors = CustomThemeColors.solid(CustomThemeColors.Default.second),
    val customThemeGradientEnabled: Boolean = false,
    val availableThemes: List<AppTheme> = availableAppThemes(CosmeticEntitlements.None),
    val lockedThemes: List<AppTheme> = emptyList(),
    val selectedFont: AppFont = AppFont.INTER,
    val availableFonts: List<AppFont> = AppFont.entries.toList(),
    val amoledMode: Boolean = false,
    val amoledSurfacesMode: Boolean = false,
    val settingsUiStyle: SettingsUiStyle = SettingsUiStyle.CLASSIC,
    val availableSettingsUiStyles: List<SettingsUiStyle> = SettingsUiStyle.entries.toList(),
    val screensaverEnabled: Boolean = true,
    val screensaverTimeoutMinutes: Int = ThemeDataStore.DEFAULT_SCREENSAVER_TIMEOUT_MINUTES,
    val screensaverDimPercent: Int = ThemeDataStore.DEFAULT_SCREENSAVER_DIM_PERCENT
)

sealed class ThemeSettingsEvent {
    data class SelectTheme(val theme: AppTheme) : ThemeSettingsEvent()
    data class SaveCustomTheme(val colors: CustomThemeColors) : ThemeSettingsEvent()
    data class SelectFont(val font: AppFont) : ThemeSettingsEvent()
    data class ToggleAmoledMode(val enabled: Boolean) : ThemeSettingsEvent()
    data class ToggleAmoledSurfacesMode(val enabled: Boolean) : ThemeSettingsEvent()
    data class SelectSettingsUiStyle(val style: SettingsUiStyle) : ThemeSettingsEvent()
    data class ToggleScreensaver(val enabled: Boolean) : ThemeSettingsEvent()
    data class SelectScreensaverTimeout(val minutes: Int) : ThemeSettingsEvent()
    data class SelectScreensaverDim(val percent: Int) : ThemeSettingsEvent()
    data object DismissAppIconFailure : ThemeSettingsEvent()
}

@HiltViewModel
class ThemeSettingsViewModel @Inject constructor(
    private val themeDataStore: ThemeDataStore,
    private val memberAccessRepository: MemberAccessRepository,
    private val appIconManager: AppIconManager,
    private val supportNuvioDataStore: SupportNuvioDataStore
) : ViewModel() {

    private val _uiState = MutableStateFlow(ThemeSettingsUiState())
    val uiState: StateFlow<ThemeSettingsUiState> = _uiState.asStateFlow()
    val appIconState = appIconManager.state

    private var restoreStyleFocus = false

    fun consumeStyleFocusRestore(): Boolean {
        val pending = restoreStyleFocus
        restoreStyleFocus = false
        return pending
    }

    init {
        viewModelScope.launch {
            combine(
                themeDataStore.themeSelection,
                memberAccessRepository.access
            ) { selection, memberAccess ->
                val entitlements = memberAccess.entitlements
                Triple(
                    selection.copy(
                        theme = resolveAppTheme(selection.theme, entitlements),
                        customColors = resolveCustomThemeColors(selection.customColors, memberAccess.tier)
                    ),
                    availableAppThemes(entitlements),
                    memberAccess.tier != null
                )
            }
                .distinctUntilChanged()
                .collectLatest { (selection, availableThemes, gradientEnabled) ->
                    _uiState.update { state ->
                        state.copy(
                            themesLoaded = true,
                            selectedTheme = selection.theme ?: AppTheme.SILVER,
                            customThemeColors = selection.customColors,
                            customThemeGradientEnabled = gradientEnabled,
                            availableThemes = availableThemes
                        )
                    }
                }
        }
        viewModelScope.launch {
            combine(
                memberAccessRepository.access,
                supportNuvioDataStore.suggestionsHidden
            ) { memberAccess, hidden ->
                if (hidden || memberAccess.tier != null || !AppFeaturePolicy.supportNuvioEnabled) emptyList()
                else lockedSupporterThemes(memberAccess.entitlements)
            }
                .distinctUntilChanged()
                .collectLatest { locked ->
                    _uiState.update { state ->
                        if (state.lockedThemes == locked) state else state.copy(lockedThemes = locked)
                    }
                }
        }
        viewModelScope.launch {
            themeDataStore.selectedFont
                .distinctUntilChanged()
                .collectLatest { font ->
                    _uiState.update { state ->
                        if (state.selectedFont == font) state else state.copy(selectedFont = font)
                    }
                }
        }
        viewModelScope.launch {
            themeDataStore.amoledMode
                .distinctUntilChanged()
                .collectLatest { enabled ->
                    _uiState.update { state ->
                        if (state.amoledMode == enabled) state else state.copy(amoledMode = enabled)
                    }
                }
        }
        viewModelScope.launch {
            themeDataStore.amoledSurfacesMode
                .distinctUntilChanged()
                .collectLatest { enabled ->
                    _uiState.update { state ->
                        if (state.amoledSurfacesMode == enabled) state else state.copy(amoledSurfacesMode = enabled)
                    }
                }
        }
        viewModelScope.launch {
            themeDataStore.settingsUiStyle
                .distinctUntilChanged()
                .collectLatest { style ->
                    _uiState.update { state ->
                        if (state.settingsUiStyle == style) state else state.copy(settingsUiStyle = style)
                    }
                }
        }
        viewModelScope.launch {
            themeDataStore.screensaverEnabled
                .distinctUntilChanged()
                .collectLatest { enabled ->
                    _uiState.update { state ->
                        if (state.screensaverEnabled == enabled) state else state.copy(screensaverEnabled = enabled)
                    }
                }
        }
        viewModelScope.launch {
            themeDataStore.screensaverTimeoutMinutes
                .distinctUntilChanged()
                .collectLatest { minutes ->
                    _uiState.update { state ->
                        if (state.screensaverTimeoutMinutes == minutes) state else state.copy(screensaverTimeoutMinutes = minutes)
                    }
                }
        }
        viewModelScope.launch {
            themeDataStore.screensaverDimPercent
                .distinctUntilChanged()
                .collectLatest { percent ->
                    _uiState.update { state ->
                        if (state.screensaverDimPercent == percent) state else state.copy(screensaverDimPercent = percent)
                    }
                }
        }
    }

    private fun currentTheme(): AppTheme {
        return _uiState.value.selectedTheme
    }

    fun onEvent(event: ThemeSettingsEvent) {
        when (event) {
            is ThemeSettingsEvent.SelectTheme -> selectTheme(event.theme)
            is ThemeSettingsEvent.SaveCustomTheme -> saveCustomTheme(event.colors)
            is ThemeSettingsEvent.SelectFont -> selectFont(event.font)
            is ThemeSettingsEvent.ToggleAmoledMode -> setAmoledMode(event.enabled)
            is ThemeSettingsEvent.ToggleAmoledSurfacesMode -> setAmoledSurfacesMode(event.enabled)
            is ThemeSettingsEvent.SelectSettingsUiStyle -> selectSettingsUiStyle(event.style)
            is ThemeSettingsEvent.ToggleScreensaver -> setScreensaverEnabled(event.enabled)
            is ThemeSettingsEvent.SelectScreensaverTimeout -> setScreensaverTimeout(event.minutes)
            is ThemeSettingsEvent.SelectScreensaverDim -> setScreensaverDim(event.percent)
            ThemeSettingsEvent.DismissAppIconFailure -> appIconManager.clearFailure()
        }
    }

    fun selectAppIcon(choice: AppIconChoice): Boolean {
        val entitlements = memberAccessRepository.access.value.entitlements
        if (!canUseAppIcon(entitlements, choice, appIconManager.state.value.selected)) return false
        return appIconManager.select(choice)
    }

    private fun selectTheme(theme: AppTheme) {
        if (currentTheme() == theme) return
        viewModelScope.launch {
            val access = memberAccessRepository.access.value
            if (theme !in availableAppThemes(access.entitlements)) return@launch
            themeDataStore.setTheme(theme)
        }
    }

    private fun saveCustomTheme(colors: CustomThemeColors) {
        viewModelScope.launch {
            val access = memberAccessRepository.access.value
            themeDataStore.setCustomTheme(resolveCustomThemeColors(colors, access.tier))
        }
    }

    private fun selectFont(font: AppFont) {
        if (_uiState.value.selectedFont == font) return
        viewModelScope.launch {
            themeDataStore.setFont(font)
        }
    }

    private fun setAmoledMode(enabled: Boolean) {
        if (_uiState.value.amoledMode == enabled) return
        viewModelScope.launch {
            themeDataStore.setAmoledMode(enabled)
        }
    }

    private fun setAmoledSurfacesMode(enabled: Boolean) {
        if (_uiState.value.amoledSurfacesMode == enabled) return
        viewModelScope.launch {
            themeDataStore.setAmoledSurfacesMode(enabled)
        }
    }

    private fun selectSettingsUiStyle(style: SettingsUiStyle) {
        if (_uiState.value.settingsUiStyle == style) return
        restoreStyleFocus = true
        viewModelScope.launch {
            themeDataStore.setSettingsUiStyle(style)
        }
    }

    private fun setScreensaverEnabled(enabled: Boolean) {
        if (_uiState.value.screensaverEnabled == enabled) return
        viewModelScope.launch {
            themeDataStore.setScreensaverEnabled(enabled)
        }
    }

    private fun setScreensaverTimeout(minutes: Int) {
        if (_uiState.value.screensaverTimeoutMinutes == minutes) return
        viewModelScope.launch {
            themeDataStore.setScreensaverTimeoutMinutes(minutes)
        }
    }

    private fun setScreensaverDim(percent: Int) {
        if (_uiState.value.screensaverDimPercent == percent) return
        viewModelScope.launch {
            themeDataStore.setScreensaverDimPercent(percent)
        }
    }
}
