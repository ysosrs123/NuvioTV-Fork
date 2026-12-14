package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.AppFont
import com.nuvio.tv.domain.model.AppTheme
import com.nuvio.tv.domain.model.CustomThemeColors
import com.nuvio.tv.domain.model.SettingsUiStyle
import com.nuvio.tv.domain.model.ThemeSelection
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ThemeDataStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    companion object {
        private const val FEATURE = "theme_settings"
        const val DEFAULT_SCREENSAVER_TIMEOUT_MINUTES = 2
        const val DEFAULT_SCREENSAVER_DIM_PERCENT = 85
        private const val PREVIOUS_SCREENSAVER_TIMEOUT_MINUTES = 5
        private const val PREVIOUS_SCREENSAVER_DIM_PERCENT = 70
    }

    private fun store(profileId: Int = profileManager.activeProfileId.value) =
        factory.get(profileId, FEATURE)

    @Volatile
    internal var storeLookupDispatcher: CoroutineDispatcher = Dispatchers.IO

    private fun profileData(profileId: Int): Flow<Preferences> =
        factory.dataOffMain(profileId, FEATURE, storeLookupDispatcher)

    /** On a box updated from before the Obsidian defaults, a profile keeps the colour theme and dimming it had. */
    suspend fun keepPreviousDefaults(profileId: Int) {
        store(profileId).edit {
            if (themeKey !in it) it[themeKey] = "GLASS"
            if (screensaverTimeoutKey !in it) it[screensaverTimeoutKey] = PREVIOUS_SCREENSAVER_TIMEOUT_MINUTES
            if (screensaverDimKey !in it) it[screensaverDimKey] = PREVIOUS_SCREENSAVER_DIM_PERCENT
        }
    }

    private val themeKey = stringPreferencesKey("selected_theme")
    private val customThemeColorsKey = stringPreferencesKey("custom_theme_colors")
    private val fontKey = stringPreferencesKey("selected_font")
    private val amoledModeKey = booleanPreferencesKey("amoled_mode")
    private val amoledSurfacesModeKey = booleanPreferencesKey("amoled_surfaces_mode")
    private val settingsUiStyleKey = stringPreferencesKey("settings_ui_style")
    private val screensaverEnabledKey = booleanPreferencesKey("oled_screensaver_enabled")
    private val screensaverTimeoutKey = intPreferencesKey("oled_screensaver_timeout_min")
    private val screensaverDimKey = intPreferencesKey("oled_screensaver_dim_percent")

    val themeSelection: Flow<ThemeSelection> = profileManager.activeProfileId.flatMapLatest { pid ->
        profileData(pid).map { prefs ->
            ThemeSelection(
                theme = AppTheme.decode(prefs[themeKey]),
                customColors = CustomThemeColors.decode(prefs[customThemeColorsKey])
            )
        }
    }

    val selectedFont: Flow<AppFont> = profileManager.activeProfileId.flatMapLatest { pid ->
        profileData(pid).map { prefs ->
            val fontName = prefs[fontKey] ?: AppFont.INTER.name
            try {
                AppFont.valueOf(fontName)
            } catch (e: IllegalArgumentException) {
                AppFont.INTER
            }
        }
    }

    val amoledMode: Flow<Boolean> = profileManager.activeProfileId.flatMapLatest { pid ->
        profileData(pid).map { prefs ->
            prefs[amoledModeKey] ?: false
        }
    }

    val amoledSurfacesMode: Flow<Boolean> = profileManager.activeProfileId.flatMapLatest { pid ->
        profileData(pid).map { prefs ->
            prefs[amoledSurfacesModeKey] ?: false
        }
    }

    val screensaverEnabled: Flow<Boolean> = profileManager.activeProfileId.flatMapLatest { pid ->
        profileData(pid).map { prefs ->
            prefs[screensaverEnabledKey] ?: true
        }
    }

    val screensaverTimeoutMinutes: Flow<Int> = profileManager.activeProfileId.flatMapLatest { pid ->
        profileData(pid).map { prefs ->
            prefs[screensaverTimeoutKey] ?: DEFAULT_SCREENSAVER_TIMEOUT_MINUTES
        }
    }

    val screensaverDimPercent: Flow<Int> = profileManager.activeProfileId.flatMapLatest { pid ->
        profileData(pid).map { prefs ->
            prefs[screensaverDimKey] ?: DEFAULT_SCREENSAVER_DIM_PERCENT
        }
    }

    val settingsUiStyle: Flow<SettingsUiStyle> = profileManager.activeProfileId.flatMapLatest { pid ->
        profileData(pid).map { prefs ->
            prefs[settingsUiStyleKey]
            SettingsUiStyle.CLASSIC
        }
    }

    suspend fun setTheme(theme: AppTheme) {
        store().edit { prefs ->
            prefs[themeKey] = theme.name
        }
    }

    suspend fun setCustomTheme(colors: CustomThemeColors) {
        store().edit { prefs ->
            prefs[customThemeColorsKey] = colors.encode()
            prefs[themeKey] = AppTheme.CUSTOM.name
        }
    }

    suspend fun setFont(font: AppFont) {
        store().edit { prefs ->
            prefs[fontKey] = font.name
        }
    }

    suspend fun setAmoledMode(enabled: Boolean) {
        store().edit { prefs ->
            prefs[amoledModeKey] = enabled
            if (!enabled) {
                prefs[amoledSurfacesModeKey] = false
            }
        }
    }

    suspend fun setAmoledSurfacesMode(enabled: Boolean) {
        store().edit { prefs ->
            prefs[amoledSurfacesModeKey] = enabled
        }
    }

    suspend fun setScreensaverEnabled(enabled: Boolean) {
        store().edit { prefs ->
            prefs[screensaverEnabledKey] = enabled
        }
    }

    suspend fun setScreensaverTimeoutMinutes(minutes: Int) {
        store().edit { prefs ->
            prefs[screensaverTimeoutKey] = minutes
        }
    }

    suspend fun setScreensaverDimPercent(percent: Int) {
        store().edit { prefs ->
            prefs[screensaverDimKey] = percent
        }
    }

    suspend fun setSettingsUiStyle(style: SettingsUiStyle) {
        store().edit { prefs ->
            prefs[settingsUiStyleKey] = style.name
        }
    }

    /** The theme name as stored, before the old Glass and Obsidian themes are read as Silver. */
    internal suspend fun storedThemeName(profileId: Int): String? = factory.get(profileId, FEATURE).data.first()[themeKey]

    internal suspend fun settleSilver(profileId: Int) {
        factory.get(profileId, FEATURE).edit {
            if (it[themeKey] == "GLASS" || it[themeKey] == "OBSIDIAN") it[themeKey] = AppTheme.SILVER.name
        }
    }

    suspend fun getThemeForProfile(profileId: Int): AppTheme? {
        val prefs = factory.get(profileId, FEATURE).data.first()
        return AppTheme.decode(prefs[themeKey])
    }

    fun observeThemeForProfile(profileId: Int): Flow<AppTheme?> =
        factory.get(profileId, FEATURE).data.map { prefs ->
            AppTheme.decode(prefs[themeKey])
        }
}
