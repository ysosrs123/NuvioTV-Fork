package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey

/**
 * What Arc itself writes into the player settings of a profile that nobody has set anything for. Every key the
 * upkeep in [PlayerSettingsDataStore] writes on an empty profile belongs here, or a new viewer counts as an existing one.
 */
internal object PlayerSettingsUpkeep {
    /**
     * True when the profile's settings were empty the first time Arc opened it here, false once the account turned out
     * to have a copy. Missing on every profile that is older than this mark.
     */
    val newHereKey = booleanPreferencesKey("migration_profile_new_here")

    /** Set with the audio languages Arc itself gives a new viewer, so those don't count as a choice. */
    val audioSeededKey = booleanPreferencesKey("migration_new_viewer_audio_seeded")

    val values: Map<String, Any> = mapOf(
        "min_buffer_ms" to BufferSettings.DEFAULT_MIN_BUFFER_MS,
        "max_buffer_ms" to BufferSettings.DEFAULT_MAX_BUFFER_MS,
        "buffer_for_playback_after_rebuffer_ms" to BufferSettings.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
        "target_buffer_size_mb" to BufferSettings.DEFAULT_TARGET_BUFFER_SIZE_MB,
        "back_buffer_duration_ms" to BufferSettings.DEFAULT_BACK_BUFFER_DURATION_MS,
        "vod_cache_enabled" to PlayerSettings.DEFAULT_VOD_CACHE_ENABLED,
        "buffer_budget_managed" to true,
        "subtitle_hdr_style_enabled" to false
    ) + setOf(
        newHereKey.name,
        "migration_load_control_defaults_aligned_done",
        "migration_load_control_defaults_retuned_done",
        "migration_load_control_min_buffer_retuned_done",
        "migration_vod_cache_split_done",
        "migration_back_buffer_duration_bumped_done",
        "migration_max_buffer_bumped_done",
        "migration_target_buffer_size_bumped_done",
        "migration_after_rebuffer_lowered_done",
        "migration_back_buffer_duration_reduced_done",
        "migration_back_buffer_budget_done",
        "migration_target_buffer_size_reduced_done",
        "migration_allow_large_target_buffer_off_done",
        "migration_buffer_budget_managed_exo_done",
        "migration_vod_cache_back_buffer_zeroed_done"
    ).associateWith { true }

    /** A new profile in which neither the viewer nor the account has set anything. */
    fun isNew(prefs: Preferences): Boolean =
        prefs[newHereKey] == true && prefs.asMap().all { (key, value) -> values[key.name] == value || isSeededAudio(prefs, key.name, value) }

    private fun isSeededAudio(prefs: Preferences, name: String, value: Any): Boolean = prefs[audioSeededKey] == true && when (name) {
        audioSeededKey.name, "secondary_preferred_audio_language" -> true
        "preferred_audio_language" -> value == AudioLanguageOption.ORIGINAL
        else -> false
    }
}
