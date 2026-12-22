package com.nuvio.tv.data.local

import androidx.datastore.preferences.core.*
import com.nuvio.tv.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class V2AppearancePreferenceStoreTest {
    private fun stored(vararg pairs: Preferences.Pair<*>) = mutablePreferencesOf(*pairs)
    private val style = stringPreferencesKey("visual_style")
    private val focus = stringPreferencesKey("focus_style")
    private val tint = stringPreferencesKey("glass_tint_mode")
    private val accent = stringPreferencesKey("accent_mode")
    private val background = stringPreferencesKey("settings_background")
    private val preset = stringPreferencesKey("glass_preset")

    @Test fun `saved appearance is read back`() {
        val saved = stored(
            style to "LIQUID_GLASS",
            tint to "NEUTRAL",
            focus to "GLOW",
            stringPreferencesKey("player_chrome_style") to "INVISIBLE",
            booleanPreferencesKey("intro_animation_enabled") to false
        )
        val decoded = V2AppearancePreferenceStore.decode(saved)
        assertEquals(GlassPreset.BALANCED, decoded.glassPreset)
        assertEquals(VisualStyle.LIQUID_GLASS, decoded.visualStyle)
        assertEquals(GlassTintMode.NEUTRAL, decoded.glassTintMode)
        assertEquals(FocusStyle.GLOW, decoded.focusStyle)
        assertEquals(PlayerChromeStyle.INVISIBLE, decoded.playerChromeStyle)
        assertFalse(decoded.introAnimationEnabled)
    }

    @Test fun `old focus styles read as the style that looked the same`() {
        assertEquals(FocusStyle.OUTLINE, V2AppearancePreferenceStore.decode(stored(focus to "GLASS_LIFT")).focusStyle)
        assertEquals(FocusStyle.GLOW, V2AppearancePreferenceStore.decode(stored(focus to "CINEMATIC_FOCUS")).focusStyle)
        assertEquals(FocusStyle.GLINT, V2AppearancePreferenceStore.decode(stored(focus to "GLINT")).focusStyle)
        assertEquals(FocusStyle.GLINT, V2AppearancePreferenceStore.decode(stored(focus to "FUTURE")).focusStyle)
    }

    @Test fun `the artwork glass tint becomes the accent tint with the accent from the artwork`() {
        val decoded = V2AppearancePreferenceStore.decode(stored(tint to "ARTWORK", accent to "FIXED_THEME"))
        assertEquals(GlassTintMode.ACCENT, decoded.glassTintMode)
        assertEquals(AccentMode.ADAPTIVE_ARTWORK, decoded.accentMode)
    }

    @Test fun `every Glass colour is read back by its own name, and From the artwork is not the old artwork tint`() {
        GlassTintMode.entries.forEach {
            assertEquals(it, V2AppearancePreferenceStore.decode(stored(tint to it.name)).glassTintMode)
        }
        val artwork = V2AppearancePreferenceStore.decode(stored(tint to "FROM_ARTWORK", accent to "FIXED_THEME"))
        assertEquals(GlassTintMode.FROM_ARTWORK, artwork.glassTintMode)
        assertEquals(AccentMode.FIXED_THEME, artwork.accentMode)
        assertEquals(GlassTintMode.NEUTRAL, V2AppearancePreferenceStore.decode(stored(tint to "FUTURE")).glassTintMode)
    }

    @Test fun `the Custom glass colour keeps only its colour, and the accent switch starts off`() {
        val custom = intPreferencesKey("glass_tint_custom")
        assertEquals(0xA8814F, V2AppearancePreferenceStore.decode(stored(custom to 0xFFA8814F.toInt())).glassTintCustom)
        val fresh = V2AppearancePreferenceStore.decode(emptyPreferences())
        assertEquals(V2AppearancePreferences.DEFAULT_CUSTOM_TINT, fresh.glassTintCustom)
        assertFalse(fresh.matchAccentToGlass)
        assertTrue(V2AppearancePreferenceStore.decode(stored(booleanPreferencesKey("match_accent_to_glass") to true)).matchAccentToGlass)
    }

    @Test fun `the three page colours become Plain`() {
        listOf("PURE_LIQUID_DARK", "MIDNIGHT", "CHARCOAL").forEach {
            assertEquals(SettingsBackground.PLAIN, V2AppearancePreferenceStore.decode(stored(background to it)).settingsBackground)
        }
        assertEquals(SettingsBackground.HERO, V2AppearancePreferenceStore.decode(stored(background to "HERO")).settingsBackground)
        assertEquals(SettingsBackground.POSTERS, V2AppearancePreferenceStore.decode(stored(background to "FUTURE")).settingsBackground)
    }

    @Test fun `fine tuned frost lands on the nearest step`() {
        val saved = stored(
            preset to "LIGHT_FROST",
            intPreferencesKey("glass_transparency_percent") to 25,
            intPreferencesKey("glass_blur_strength_percent") to 80
        )
        val decoded = V2AppearancePreferenceStore.decode(saved)
        assertEquals(GlassPreset.FROSTED, decoded.glassPreset)
        assertEquals(40, decoded.glassTransparencyPercent)
        assertEquals(100, decoded.glassBlurStrengthPercent)
        GlassPreset.entries.forEach { assertEquals(it, V2AppearancePreferenceStore.nearestFrost(it.transparencyPercent, it.blurStrengthPercent)) }
        assertEquals(GlassPreset.CLEAR, V2AppearancePreferenceStore.nearestFrost(90, 10))
        V2AppearancePreferenceStore.tidyUp(saved, "OCEAN")
        assertEquals("FROSTED", saved[preset])
        assertEquals(null, saved[intPreferencesKey("glass_transparency_percent")])
    }

    @Test fun `saving drops the settings the tidy-up removed`() {
        val saved = stored(
            stringPreferencesKey("settings_presentation") to "GLASS",
            booleanPreferencesKey("obsidian_texture") to false,
            booleanPreferencesKey("obsidian_edge") to false,
            booleanPreferencesKey("cut_edges") to true,
            intPreferencesKey("glass_transparency_percent") to 25,
            intPreferencesKey("glass_blur_strength_percent") to 80
        )
        V2AppearancePreferenceStore.encode(saved, V2AppearancePreferenceStore.decode(saved))
        assertEquals(
            setOf("visual_style", "navigation_style", "focus_style", "glint_ring", "accent_mode", "glass_tint_mode", "settings_background",
                "player_chrome_style", "intro_animation_enabled", "intro_sound_enabled", "intro_style", "glass_preset",
                "profile_picker_posters",
                "original_obsidian", "glass_tint_custom", "match_accent_to_glass", "original_liquid_glass"),
            saved.asMap().keys.map { it.name }.toSet()
        )
    }

    @Test fun `intro glow follows the look until it is chosen`() {
        val saved = stored()
        val fresh = V2AppearancePreferenceStore.decode(saved)
        assertEquals(null, fresh.introGlowEnabled)
        assertEquals(true, fresh.introGlow(pureBlack = false))
        assertEquals(false, fresh.introGlow(pureBlack = true))
        V2AppearancePreferenceStore.encode(saved, fresh.copy(introGlowEnabled = true))
        assertEquals(true, V2AppearancePreferenceStore.decode(saved).introGlow(pureBlack = true))
        V2AppearancePreferenceStore.encode(saved, fresh)
        assertEquals(null, V2AppearancePreferenceStore.decode(saved).introGlowEnabled)
    }

    @Test fun `every value survives a save`() {
        val saved = stored()
        val each = V2AppearancePreferences(
            visualStyle = VisualStyle.PURE_BLACK, navigationStyle = NavigationStyle.TOP_NAVIGATION, focusStyle = FocusStyle.OUTLINE,
            accentMode = AccentMode.ADAPTIVE_ARTWORK, glassTintMode = GlassTintMode.ACCENT, settingsBackground = SettingsBackground.PLAIN,
            playerChromeStyle = PlayerChromeStyle.CONTROL_DECK, introAnimationEnabled = false, introSoundEnabled = false,
            introStyle = com.nuvio.tv.domain.model.IntroStyle.IGNITION, introGlowEnabled = false,
            glassPreset = GlassPreset.FROSTED, profilePickerPosters = false, originalObsidian = true,
            glassTintCustom = 0x123456, matchAccentToGlass = true, originalLiquidGlass = true
        )
        V2AppearancePreferenceStore.encode(saved, each)
        assertEquals(each, V2AppearancePreferenceStore.decode(saved))
    }

    @Test fun `a fresh box gets Glint and the poster page`() {
        val defaults = V2AppearancePreferenceStore.decode(emptyPreferences())
        assertEquals(FocusStyle.GLINT, defaults.focusStyle)
        assertEquals(SettingsBackground.POSTERS, defaults.settingsBackground)
        assertEquals(V2AppearancePreferences(), defaults)
    }

    @Test fun `a fresh box gets Liquid Glass with Clear glass and the Prism ring`() {
        val defaults = V2AppearancePreferenceStore.decode(emptyPreferences())
        assertEquals(VisualStyle.LIQUID_GLASS, defaults.visualStyle)
        assertEquals(GlassTintMode.NEUTRAL, defaults.glassTintMode)
        assertEquals(GlintRing.PRISM, defaults.glintRing)
    }

    @Test fun `a ring that follows the look is saved and read back as following the look`() {
        val glint = stringPreferencesKey("glint_ring")
        val saved = stored()
        V2AppearancePreferenceStore.encode(saved, V2AppearancePreferences(glintRing = null))
        assertEquals("FOLLOW_LOOK", saved[glint])
        assertNull(V2AppearancePreferenceStore.decode(saved).glintRing)
        GlintRing.entries.forEach { ring ->
            V2AppearancePreferenceStore.encode(saved, V2AppearancePreferences(glintRing = ring))
            assertEquals(ring, V2AppearancePreferenceStore.decode(saved).glintRing)
        }
    }

    private fun tidy(theme: String?, vararg pairs: Preferences.Pair<*>): V2AppearancePreferences {
        val p = stored(*pairs)
        V2AppearancePreferenceStore.tidyUp(p, theme)
        return V2AppearancePreferenceStore.decode(p)
    }

    @Test fun `an updated box that never chose a focus style keeps Glow, unless its theme glinted`() {
        val p = stored(style to "CINEMATIC_GLASS")
        V2AppearancePreferenceStore.tidyUp(p, "OCEAN", updatedBox = true)
        assertEquals("GLOW", p[focus])
        val glass = stored(style to "CINEMATIC_GLASS")
        V2AppearancePreferenceStore.tidyUp(glass, "GLASS", updatedBox = true)
        assertEquals("GLINT", glass[focus])
    }

    @Test fun `a fresh install gets nothing written, so it follows the defaults`() {
        val p = stored()
        V2AppearancePreferenceStore.tidyUp(p, null, updatedBox = false)
        assertTrue(p.asMap().isEmpty())
        assertEquals(FocusStyle.GLINT, V2AppearancePreferenceStore.decode(p).focusStyle)
    }

    @Test fun `only the keys that change are written`() {
        val p = stored(style to "PURE_BLACK", focus to "GLOW")
        V2AppearancePreferenceStore.tidyUp(p, "OCEAN")
        assertEquals(setOf("visual_style", "focus_style"), p.asMap().keys.map { it.name }.toSet())
    }

    @Test fun `Original on the Obsidian theme moves to Original's Obsidian Look`() {
        val original = stored()
        V2AppearancePreferenceStore.tidyUp(original, "OBSIDIAN", original = true)
        assertTrue(V2AppearancePreferenceStore.decode(original).originalObsidian)
        val arc = stored()
        V2AppearancePreferenceStore.tidyUp(arc, "OBSIDIAN", original = false)
        assertFalse(V2AppearancePreferenceStore.decode(arc).originalObsidian)
    }

    @Test fun `the Glass theme never took the accent from the artwork`() {
        val moved = tidy("GLASS", style to "PURE_BLACK", accent to "ADAPTIVE_ARTWORK", tint to "ARTWORK")
        assertEquals(AccentMode.FIXED_THEME, moved.accentMode)
        assertEquals(GlassTintMode.NEUTRAL, moved.glassTintMode)
    }

    @Test fun `Original's Look reads from its switches`() {
        assertEquals(OriginalLook.STANDARD, OriginalLook.of(amoled = false, obsidian = false))
        assertEquals(OriginalLook.PURE_BLACK, OriginalLook.of(amoled = true, obsidian = false))
        assertEquals(OriginalLook.OBSIDIAN, OriginalLook.of(amoled = false, obsidian = true))
        assertEquals(OriginalLook.OBSIDIAN, OriginalLook.of(amoled = true, obsidian = true))
    }

    @Test fun `Obsidian with its edges and stone off lands on Obsidian with Glint`() {
        val moved = tidy("OBSIDIAN",
            style to "OBSIDIAN", focus to "CINEMATIC_FOCUS",
            booleanPreferencesKey("obsidian_texture") to false, booleanPreferencesKey("obsidian_edge") to false)
        assertEquals(VisualStyle.OBSIDIAN, moved.visualStyle)
        assertEquals(FocusStyle.GLINT, moved.focusStyle)
    }

    @Test fun `the Obsidian theme's prism ring was there with either focus style`() {
        assertEquals(FocusStyle.GLINT, tidy("OBSIDIAN", style to "PURE_BLACK", focus to "GLASS_LIFT").focusStyle)
    }

    @Test fun `the Glass theme on Cinematic Glass becomes Frost Clear with no tint`() {
        val moved = tidy("GLASS", style to "CINEMATIC_GLASS", preset to "FROSTED", tint to "ACCENT", focus to "CINEMATIC_FOCUS")
        assertEquals(VisualStyle.CINEMATIC_GLASS, moved.visualStyle)
        assertEquals(GlassPreset.CLEAR, moved.glassPreset)
        assertEquals(GlassTintMode.NEUTRAL, moved.glassTintMode)
        assertEquals(FocusStyle.GLINT, moved.focusStyle)
    }

    @Test fun `the Glass theme keeps a plain outline and its frost on other looks`() {
        val moved = tidy("GLASS", style to "PURE_BLACK", preset to "FROSTED", focus to "GLASS_LIFT")
        assertEquals(GlassPreset.FROSTED, moved.glassPreset)
        assertEquals(FocusStyle.OUTLINE, moved.focusStyle)
    }

    @Test fun `Pure Liquid Dark reads as Liquid Glass with the Midnight tint, in backups too`() {
        val decoded = V2AppearancePreferenceStore.decode(stored(style to "PURE_LIQUID_DARK", tint to "ACCENT"))
        assertEquals(VisualStyle.LIQUID_GLASS, decoded.visualStyle)
        assertEquals(GlassTintMode.MIDNIGHT, decoded.glassTintMode)
        assertEquals(VisualStyle.LIQUID_GLASS, VisualStyle.decode("PURE_LIQUID_DARK"))
        assertEquals(VisualStyle.OBSIDIAN, VisualStyle.decode("OBSIDIAN"))
        assertEquals(null, VisualStyle.decode("FUTURE"))
    }

    @Test fun `the tidy-up writes Liquid Glass and Midnight for Pure Liquid Dark, whatever the colour theme`() {
        for (theme in listOf("OCEAN", "GLASS", null)) {
            val p = stored(style to "PURE_LIQUID_DARK", tint to "NEUTRAL")
            V2AppearancePreferenceStore.tidyUp(p, theme)
            assertEquals("LIQUID_GLASS", p[style])
            assertEquals("MIDNIGHT", p[tint])
            V2AppearancePreferenceStore.tidyUp(p, theme)
            assertEquals("MIDNIGHT", p[tint])
        }
    }

    @Test fun `the Glass theme keeps a glass colour of its own and drops the rest`() {
        assertEquals(GlassTintMode.AMBER, tidy("GLASS", style to "LIQUID_GLASS", tint to "AMBER").glassTintMode)
        assertEquals(GlassTintMode.CUSTOM, tidy("GLASS", style to "LIQUID_GLASS", tint to "CUSTOM").glassTintMode)
        assertEquals(GlassTintMode.NEUTRAL, tidy("GLASS", style to "LIQUID_GLASS", tint to "ACCENT").glassTintMode)
        assertEquals(GlassTintMode.ACCENT, tidy("OCEAN", style to "LIQUID_GLASS", tint to "ACCENT").glassTintMode)
    }

    @Test fun `the move to Clear takes only the Accent colour`() {
        GlassTintMode.entries.forEach {
            val p = stored(tint to it.name)
            V2AppearancePreferenceStore.startOnClear(p)
            assertEquals(if (it == GlassTintMode.ACCENT) GlassTintMode.NEUTRAL.name else it.name, p[tint])
        }
        val artworkTint = stored(tint to "ARTWORK")
        V2AppearancePreferenceStore.startOnClear(artworkTint)
        assertEquals("ARTWORK", artworkTint[tint])
        val never = stored()
        V2AppearancePreferenceStore.startOnClear(never)
        assertTrue(never.asMap().isEmpty())
    }

    @Test fun `a chosen Liquid Glass keeps its own tint`() {
        val decoded = V2AppearancePreferenceStore.decode(stored(style to "LIQUID_GLASS", tint to "AMBER"))
        assertEquals(GlassTintMode.AMBER, decoded.glassTintMode)
    }

    @Test fun `other colour themes keep what they chose`() {
        val moved = tidy("OCEAN", style to "CINEMATIC_GLASS", preset to "FROSTED", tint to "ACCENT", focus to "CINEMATIC_FOCUS",
            background to "MIDNIGHT")
        assertEquals(GlassPreset.FROSTED, moved.glassPreset)
        assertEquals(GlassTintMode.ACCENT, moved.glassTintMode)
        assertEquals(FocusStyle.GLOW, moved.focusStyle)
        assertEquals(SettingsBackground.PLAIN, moved.settingsBackground)
    }

    @Test fun `running the tidy-up twice changes nothing more`() {
        val p = stored(style to "CINEMATIC_GLASS", preset to "BALANCED", focus to "GLASS_LIFT", tint to "ARTWORK")
        V2AppearancePreferenceStore.tidyUp(p, "OCEAN")
        val once = V2AppearancePreferenceStore.decode(p)
        V2AppearancePreferenceStore.tidyUp(p, "OCEAN")
        assertEquals(once, V2AppearancePreferenceStore.decode(p))
        assertEquals(AccentMode.ADAPTIVE_ARTWORK, once.accentMode)
    }

    @Test fun `an artwork colour saved before the switch comes back as the switch on, and turns off and on`() {
        val saved = V2AppearancePreferenceStore.decode(stored(accent to "ADAPTIVE_ARTWORK"))
        assertEquals(AccentMode.ADAPTIVE_ARTWORK, saved.accentMode)
        val off = saved.withArtworkFollowToggled()
        assertEquals(saved.copy(accentMode = AccentMode.FIXED_THEME), off)
        assertEquals(saved, off.withArtworkFollowToggled())
    }
}
