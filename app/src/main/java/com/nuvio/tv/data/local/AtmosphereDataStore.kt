package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.domain.model.AtmosphereAmount
import com.nuvio.tv.domain.model.AtmosphereMode
import com.nuvio.tv.domain.model.AtmosphereSettings
import com.nuvio.tv.domain.model.AtmosphereTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class AtmosphereDataStore @Inject constructor(
    private val factory: ProfileDataStoreFactory,
    private val profileManager: ProfileManager
) {
    companion object {
        const val FEATURE = "atmosphere"
    }

    private fun store() = factory.get(profileManager.activeProfileId.value, FEATURE)

    /** On a box updated from before the special-days default, a profile that never chose keeps Atmosphere off. */
    suspend fun keepPreviousDefaults(profileId: Int) {
        factory.get(profileId, FEATURE).edit { if (modeKey !in it) it[modeKey] = AtmosphereMode.OFF.name }
    }

    private val modeKey = stringPreferencesKey("atmosphere_mode")
    private val alwaysThemeKey = stringPreferencesKey("atmosphere_always_theme")
    private val skippedKey = stringPreferencesKey("atmosphere_skipped_special_days")
    private val amountKey = stringPreferencesKey("atmosphere_amount")
    private val openingSoundKey = booleanPreferencesKey("atmosphere_opening_sound")
    private val momentSoundsKey = booleanPreferencesKey("atmosphere_moment_sounds")
    private val backgroundSoundKey = booleanPreferencesKey("atmosphere_background_sound")
    private val lessFlashingKey = booleanPreferencesKey("atmosphere_less_flashing")
    private val avatarDecorationsKey = booleanPreferencesKey("atmosphere_avatar_decorations")
    private val greetingKey = booleanPreferencesKey("atmosphere_greeting")

    /** Each value with the profile it was read for, so a reader can tell a switch that has not arrived yet. */
    val settingsByProfile: Flow<Pair<Int, AtmosphereSettings>> = profileManager.activeProfileId.flatMapLatest { pid ->
        factory.get(pid, FEATURE).data.map { pid to read(it) }
    }.distinctUntilChanged()

    val settings: Flow<AtmosphereSettings> = settingsByProfile.map { it.second }.distinctUntilChanged()

    /** Any profile's settings, not only the active one's; Who's watching reads each avatar's own. */
    suspend fun settingsFor(profileId: Int): AtmosphereSettings = read(factory.get(profileId, FEATURE).data.first())

    private fun read(prefs: Preferences): AtmosphereSettings {
        val defaults = AtmosphereSettings()
        return AtmosphereSettings(
            mode = AtmosphereMode.entries.firstOrNull { it.name == prefs[modeKey] } ?: defaults.mode,
            alwaysTheme = AtmosphereTheme.fromCode(prefs[alwaysThemeKey]) ?: defaults.alwaysTheme,
            skippedSpecialDays = prefs[skippedKey].orEmpty().split(',')
                .mapNotNull { AtmosphereTheme.fromCode(it)?.takeIf { theme -> theme.specialDay } }.toSet(),
            amount = AtmosphereAmount.entries.firstOrNull { it.name == prefs[amountKey] } ?: defaults.amount,
            openingSound = prefs[openingSoundKey] ?: defaults.openingSound,
            momentSounds = prefs[momentSoundsKey] ?: defaults.momentSounds,
            backgroundSound = prefs[backgroundSoundKey] ?: defaults.backgroundSound,
            lessFlashing = prefs[lessFlashingKey] ?: defaults.lessFlashing,
            avatarDecorations = prefs[avatarDecorationsKey] ?: defaults.avatarDecorations,
            greeting = prefs[greetingKey] ?: defaults.greeting
        )
    }

    suspend fun setMode(mode: AtmosphereMode) {
        store().edit { it[modeKey] = mode.name }
    }

    suspend fun setAlwaysTheme(theme: AtmosphereTheme) {
        store().edit { it[alwaysThemeKey] = theme.code }
    }

    suspend fun setSpecialDayEnabled(theme: AtmosphereTheme, enabled: Boolean) {
        if (!theme.specialDay) return
        store().edit { prefs ->
            val skipped = read(prefs).skippedSpecialDays
            val next = if (enabled) skipped - theme else skipped + theme
            prefs[skippedKey] = next.sortedBy { it.ordinal }.joinToString(",") { it.code }
        }
    }

    suspend fun setAmount(amount: AtmosphereAmount) {
        store().edit { it[amountKey] = amount.name }
    }

    suspend fun setOpeningSound(enabled: Boolean) {
        store().edit { it[openingSoundKey] = enabled }
    }

    suspend fun setMomentSounds(enabled: Boolean) {
        store().edit { it[momentSoundsKey] = enabled }
    }

    suspend fun setBackgroundSound(enabled: Boolean) {
        store().edit { it[backgroundSoundKey] = enabled }
    }

    suspend fun setLessFlashing(enabled: Boolean) {
        store().edit { it[lessFlashingKey] = enabled }
    }

    suspend fun setAvatarDecorations(enabled: Boolean) {
        store().edit { it[avatarDecorationsKey] = enabled }
    }

    suspend fun setGreeting(enabled: Boolean) {
        store().edit { it[greetingKey] = enabled }
    }
}
