package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.core.DataStore
import android.content.Context
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.MutablePreferences
import com.nuvio.tv.domain.model.GlassPreset
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.nuvio.tv.domain.model.AccentMode
import com.nuvio.tv.domain.model.FocusStyle
import com.nuvio.tv.domain.model.GlassTintMode
import com.nuvio.tv.domain.model.NavigationStyle
import com.nuvio.tv.domain.model.PlayerChromeStyle
import com.nuvio.tv.domain.model.SettingsBackground
import com.nuvio.tv.domain.model.V2AppearancePreferences
import com.nuvio.tv.domain.model.VisualStyle
import java.io.IOException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

// Device-level appearance also acts as the pre-profile snapshot. No hardware values go here.
private val Context.v2AppearanceDataStore by preferencesDataStore(
    name = "appearance_v2",
    corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler { androidx.datastore.preferences.core.emptyPreferences() }
)

object V2AppearancePreferenceStore {
    private val style = stringPreferencesKey("visual_style")
    private val navigation = stringPreferencesKey("navigation_style")
    private val focus = stringPreferencesKey("focus_style")
    private val glint = stringPreferencesKey("glint_ring")
    /** Stored for a ring that follows the look; no stored ring is the default, Prism. */
    private const val GLINT_FOLLOWS_LOOK = "FOLLOW_LOOK"
    private val accent = stringPreferencesKey("accent_mode")
    private val tint = stringPreferencesKey("glass_tint_mode")
    private val background = stringPreferencesKey("settings_background")
    private val settings = stringPreferencesKey("settings_presentation")
    private val player = stringPreferencesKey("player_chrome_style")
    private val intro = booleanPreferencesKey("intro_animation_enabled")
    private val introSound = booleanPreferencesKey("intro_sound_enabled")
    private val introStyle = stringPreferencesKey("intro_style")
    private val introGlow = booleanPreferencesKey("intro_glow_enabled")
    private val pickerPosters = booleanPreferencesKey("profile_picker_posters")
    private val obsidianTexture = booleanPreferencesKey("obsidian_texture")
    private val obsidianEdge = booleanPreferencesKey("obsidian_edge")
    private val cutEdges = booleanPreferencesKey("cut_edges")
    private val originalObsidian = booleanPreferencesKey("original_obsidian")
    private val tintCustom = intPreferencesKey("glass_tint_custom")
    private val matchAccent = booleanPreferencesKey("match_accent_to_glass")
    private val originalLiquid = booleanPreferencesKey("original_liquid_glass")

    private val glassPreset = stringPreferencesKey("glass_preset")
    private val transparency = intPreferencesKey("glass_transparency_percent")
    private val blurStrength = intPreferencesKey("glass_blur_strength_percent")

    // Settings the tidy-up removed: Obsidian's edge and stone are always on, cards follow the look, Frost is four steps.
    private val retiredKeys = listOf(settings, obsidianTexture, obsidianEdge, cutEdges, transparency, blurStrength)
    private const val LEGACY_ARTWORK_TINT = "ARTWORK"

    internal fun keepPreviousDefaults(p: androidx.datastore.preferences.core.MutablePreferences) {
        if (style !in p) p[style] = VisualStyle.CINEMATIC_GLASS.name
        if (glint !in p) p[glint] = GLINT_FOLLOWS_LOOK
    }

    /** A box whose defaults marker is 1 had Obsidian with the ring that follows the look. */
    internal fun keepTestBuildDefaults(p: androidx.datastore.preferences.core.MutablePreferences) {
        if (style !in p) p[style] = VisualStyle.OBSIDIAN.name
        if (glint !in p) p[glint] = GLINT_FOLLOWS_LOOK
    }

    /** Backups list the look and ring even when they were never chosen, so a restore can tell an older backup. */
    internal val backupDefaults: Map<String, String>
        get() = mapOf(style.name to VisualStyle.LIQUID_GLASS.name, glint.name to com.nuvio.tv.domain.model.GlintRing.PRISM.name)

    /** A backup without the look or ring was made before they were listed: it restores the old meaning of not set. */
    internal fun keepOlderBackupLook(p: androidx.datastore.preferences.core.MutablePreferences, restoredKeys: Set<String>) {
        if (style.name !in restoredKeys) p[style] = VisualStyle.CINEMATIC_GLASS.name
        if (glint.name !in restoredKeys) p[glint] = GLINT_FOLLOWS_LOOK
    }

    /** Clear became the glass colour everyone starts on; most stored Accent colours were written by an update. */
    internal fun startOnClear(p: androidx.datastore.preferences.core.MutablePreferences) {
        if (p[tint] == GlassTintMode.ACCENT.name) p[tint] = GlassTintMode.NEUTRAL.name
    }

    internal fun decode(p: androidx.datastore.preferences.core.Preferences): V2AppearancePreferences {
        val legacyArtworkTint = p[tint] == LEGACY_ARTWORK_TINT
        // Pure Liquid Dark became Liquid Glass with the Midnight tint.
        val liquidDark = p[style] == VisualStyle.RETIRED_LIQUID_DARK
        return V2AppearancePreferences(
            visualStyle = VisualStyle.decode(p[style]) ?: VisualStyle.LIQUID_GLASS,
            navigationStyle = NavigationStyle.entries.firstOrNull { it.name == p[navigation] } ?: NavigationStyle.FLOATING_SIDEBAR,
            focusStyle = FocusStyle.decode(p[focus]) ?: FocusStyle.GLINT,
            glintRing = if (p[glint] == GLINT_FOLLOWS_LOOK) null
                else com.nuvio.tv.domain.model.GlintRing.entries.firstOrNull { it.name == p[glint] } ?: com.nuvio.tv.domain.model.GlintRing.PRISM,
            accentMode = if (legacyArtworkTint) AccentMode.ADAPTIVE_ARTWORK
                else AccentMode.entries.firstOrNull { it.name == p[accent] } ?: AccentMode.FIXED_THEME,
            glassTintMode = if (liquidDark) GlassTintMode.MIDNIGHT else if (legacyArtworkTint) GlassTintMode.ACCENT
                else GlassTintMode.entries.firstOrNull { it.name == p[tint] } ?: GlassTintMode.NEUTRAL,
            settingsBackground = SettingsBackground.decode(p[background]) ?: SettingsBackground.POSTERS,
            playerChromeStyle = PlayerChromeStyle.entries.firstOrNull { it.name == p[player] } ?: PlayerChromeStyle.INVISIBLE,
            introAnimationEnabled = p[intro] ?: true,
            introSoundEnabled = p[introSound] ?: true,
            introStyle = com.nuvio.tv.domain.model.IntroStyle.decode(p[introStyle]),
            introGlowEnabled = p[introGlow],
            glassPreset = storedFrost(p),
            profilePickerPosters = p[pickerPosters] ?: true,
            originalObsidian = p[originalObsidian] ?: false,
            glassTintCustom = p[tintCustom]?.and(0xFFFFFF) ?: V2AppearancePreferences.DEFAULT_CUSTOM_TINT,
            matchAccentToGlass = p[matchAccent] ?: false,
            originalLiquidGlass = p[originalLiquid] ?: false
        )
    }

    fun flow(context: Context) = context.v2AppearanceDataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map(::decode)

    suspend fun update(context: Context, transform: (V2AppearancePreferences) -> V2AppearancePreferences) {
        context.v2AppearanceDataStore.edit { p ->
            encode(p, transform(decode(p)))
        }
    }

    internal fun encode(p: MutablePreferences, next: V2AppearancePreferences) {
        p[style] = next.visualStyle.name
        p[navigation] = next.navigationStyle.name
        p[focus] = next.focusStyle.name
        p[glint] = next.glintRing?.name ?: GLINT_FOLLOWS_LOOK
        p[accent] = next.accentMode.name
        p[tint] = next.glassTintMode.name
        p[background] = next.settingsBackground.name
        p[player] = next.playerChromeStyle.name
        p[intro] = next.introAnimationEnabled
        p[introSound] = next.introSoundEnabled
        p[introStyle] = next.introStyle.name
        val glow = next.introGlowEnabled
        if (glow == null) p.remove(introGlow) else p[introGlow] = glow
        p[glassPreset] = next.glassPreset.name
        p[pickerPosters] = next.profilePickerPosters
        p[originalObsidian] = next.originalObsidian
        p[tintCustom] = next.glassTintCustom and 0xFFFFFF
        p[matchAccent] = next.matchAccentToGlass
        p[originalLiquid] = next.originalLiquidGlass
        retiredKeys.forEach { p.remove(it) }
    }

    /** The Frost step; frost fine-tuned with the old sliders lands on the nearest of the four steps. */
    private fun storedFrost(p: androidx.datastore.preferences.core.Preferences): GlassPreset {
        val chosen = GlassPreset.entries.firstOrNull { it.name == p[glassPreset] } ?: GlassPreset.BALANCED
        val t = p[transparency] ?: return chosen
        val b = p[blurStrength] ?: chosen.blurStrengthPercent
        return nearestFrost(t, b)
    }

    internal fun nearestFrost(transparencyPercent: Int, blurPercent: Int): GlassPreset = GlassPreset.entries.minBy {
        val dt = it.transparencyPercent - transparencyPercent.coerceIn(0, 100)
        val db = it.blurStrengthPercent - blurPercent.coerceIn(0, 100)
        dt * dt + db * db
    }

    /**
     * The once-per-box tidy-up. Only keys that change are written, so a box that never chose a setting keeps following
     * the defaults. [theme] is the stored theme name of the profile in use; [updatedBox] is false on a fresh install;
     * [original] is true when the box uses Nuvio Original.
     * - Old names (focus styles, the artwork tint, the three page colours, fine-tuned frost) are written in their new form.
     * - The Glass and Obsidian themes became Silver. Their focus ring was a glint (Glass's glass edge with Cinematic
     *   Glow, Obsidian's prism with either style), so Glint keeps it. Glass on Cinematic Glass was the Clear Glass look,
     *   now Frosted Glass at Frost Clear; Glass never tinted its glass nor took the accent from the artwork.
     * - A box updated without a stored focus style had Cinematic Glow: it keeps Glow. A fresh install gets Glint.
     * - Nuvio Original on the Obsidian theme had the prism ring: it moves to Original's Obsidian Look.
     */
    internal fun tidyUp(p: MutablePreferences, theme: String?, updatedBox: Boolean = true, original: Boolean = false) {
        val current = decode(p)
        val wasGlass = theme == "GLASS"
        val wasObsidian = theme == "OBSIDIAN"
        val storedFocus = p[focus]
        if (p[style] == VisualStyle.RETIRED_LIQUID_DARK) {
            p[style] = VisualStyle.LIQUID_GLASS.name
            p[tint] = GlassTintMode.MIDNIGHT.name
        }
        val nextFocus = when {
            wasObsidian -> FocusStyle.GLINT
            wasGlass && (storedFocus == null || storedFocus == "CINEMATIC_FOCUS") -> FocusStyle.GLINT
            storedFocus == null && updatedBox -> FocusStyle.GLOW
            storedFocus == null -> null
            else -> current.focusStyle
        }
        nextFocus?.let { if (p[focus] != it.name) p[focus] = it.name }
        val legacyTint = p[tint] == LEGACY_ARTWORK_TINT
        when {
            // Tints that only came with Liquid Glass (Midnight for Pure Liquid Dark) were never the Glass theme's.
            wasGlass && p[tint] != null && !current.glassTintMode.ownColour -> p[tint] = GlassTintMode.NEUTRAL.name
            legacyTint -> p[tint] = GlassTintMode.ACCENT.name
        }
        when {
            wasGlass && p[accent] != null -> p[accent] = com.nuvio.tv.domain.model.AccentMode.FIXED_THEME.name
            legacyTint && !wasGlass -> p[accent] = com.nuvio.tv.domain.model.AccentMode.ADAPTIVE_ARTWORK.name
        }
        p[background]?.let { stored -> current.settingsBackground.name.takeIf { it != stored }?.let { p[background] = it } }
        val frost = if (wasGlass && current.visualStyle == VisualStyle.CINEMATIC_GLASS) GlassPreset.CLEAR else current.glassPreset
        if ((p[glassPreset] != null || p[transparency] != null || wasGlass) && p[glassPreset] != frost.name) p[glassPreset] = frost.name
        if (wasObsidian && original && p[originalObsidian] != true) p[originalObsidian] = true
        retiredKeys.forEach { p.remove(it) }
    }
}

internal fun Context.backupAppearanceStore(): DataStore<Preferences> = v2AppearanceDataStore

/** On a box updated from before the Obsidian defaults, the look it had stays: only settings it never chose are written. */
internal suspend fun Context.keepPreviousAppearanceDefaults() {
    v2AppearanceDataStore.edit { V2AppearancePreferenceStore.keepPreviousDefaults(it) }
}

internal suspend fun Context.keepTestBuildAppearanceDefaults() {
    v2AppearanceDataStore.edit { V2AppearancePreferenceStore.keepTestBuildDefaults(it) }
}

internal suspend fun Context.startAppearanceOnClearGlass() {
    v2AppearanceDataStore.edit { V2AppearancePreferenceStore.startOnClear(it) }
}

internal suspend fun Context.tidyUpAppearance(theme: String?, updatedBox: Boolean, original: Boolean) {
    v2AppearanceDataStore.edit { V2AppearancePreferenceStore.tidyUp(it, theme, updatedBox, original) }
}

/** "Follow the artwork" is stored as the accent mode; the chosen colour theme is kept apart and stays. */
internal fun V2AppearancePreferences.withArtworkFollowToggled(): V2AppearancePreferences = copy(
    accentMode = if (accentMode == AccentMode.ADAPTIVE_ARTWORK) AccentMode.FIXED_THEME else AccentMode.ADAPTIVE_ARTWORK
)
