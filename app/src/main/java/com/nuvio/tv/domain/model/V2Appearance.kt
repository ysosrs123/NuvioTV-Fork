package com.nuvio.tv.domain.model

enum class InterfaceExperience { ORIGINAL_NUVIO, NUVIO_V2 }
/**
 * The Look. CINEMATIC_GLASS is shown as Frosted Glass; the stored names stay so older backups still read. The stored
 * PURE_LIQUID_DARK reads as Liquid Glass with the Midnight tint (see [decode]).
 */
enum class VisualStyle {
    CINEMATIC_GLASS, LIQUID_GLASS, PURE_BLACK, OBSIDIAN;

    /** The solid styles: no live blur or glass effects, only opaque surfaces. */
    val isSolidDark: Boolean get() = !blursPage

    /** The see-through glass looks: the page shows through their panels, blurred where the box can. */
    val blursPage: Boolean get() = this == CINEMATIC_GLASS || this == LIQUID_GLASS

    /** The looks that show the Glass colour row. */
    val isGlass: Boolean get() = blursPage

    companion object {
        const val RETIRED_LIQUID_DARK = "PURE_LIQUID_DARK"

        fun decode(name: String?): VisualStyle? =
            if (name == RETIRED_LIQUID_DARK) LIQUID_GLASS else entries.firstOrNull { it.name == name }
    }
}
enum class NavigationStyle { FLOATING_SIDEBAR, TOP_NAVIGATION }
enum class FocusStyle {
    OUTLINE, GLOW, GLINT;

    companion object {
        /** Stored names from before the tidy-up read as the style that looked the same. */
        fun decode(name: String?): FocusStyle? = when (name) {
            "GLASS_LIFT" -> OUTLINE
            "CINEMATIC_FOCUS" -> GLOW
            else -> entries.firstOrNull { it.name == name }
        }
    }
}
/** The ring Glint draws; each look has its own, and any can be picked by hand. */
enum class GlintRing { FROST, LIQUID, STREAK, PRISM }
enum class AccentMode { FIXED_THEME, ADAPTIVE_ARTWORK }
/** The four Frost steps. */
enum class GlassPreset(val transparencyPercent: Int, val blurStrengthPercent: Int) {
    CLEAR(85, 0), LIGHT_FROST(75, 35), BALANCED(60, 65), FROSTED(40, 100)
}

/**
 * The Glass colour: NEUTRAL takes the colours of the picture behind, ACCENT the accent, the named tints their own muted
 * colour ([rgb]), FROM_ARTWORK the main colour of the title's artwork and CUSTOM the profile's own colour.
 */
enum class GlassTintMode(val rgb: Int? = null) {
    NEUTRAL, ACCENT,
    BLACK(0x0E0F12), SLATE(0x5E646C), MIDNIGHT(0x3A5478), OCEAN(0x3E7377), EMERALD(0x4C7560), AMBER(0xA8814F),
    COPPER(0x98634A), RUBY(0x86424D), ROSE(0xA3727F), AMETHYST(0x6A5F93), ICE(0x91A9B6),
    FROM_ARTWORK, CUSTOM;

    /** A fixed colour of its own (a named tint or Custom), as opposed to one that follows the picture, accent or artwork. */
    val ownColour: Boolean get() = rgb != null || this == CUSTOM
}
/** STYLE_DEFAULT follows the look, HERO is the artwork, PLAIN is the look's own plain page. */
enum class SettingsBackground {
    STYLE_DEFAULT, HERO, POSTERS, PLAIN;

    companion object {
        fun decode(name: String?): SettingsBackground? = when (name) {
            "PURE_LIQUID_DARK", "MIDNIGHT", "CHARCOAL" -> PLAIN
            else -> entries.firstOrNull { it.name == name }
        }
    }
}

enum class PlayerChromeStyle { CONTROL_DECK, INVISIBLE }
enum class UiScaleMode { AUTOMATIC, MANUAL }
enum class VisualQualityMode { AUTOMATIC, PERFORMANCE, ENHANCED, MAXIMUM }

/**
 * Nuvio Original's Look. Pure Black is AMOLED with black surfaces; Obsidian is Obsidian's pop-ups; Liquid Glass is
 * Liquid Glass's pop-ups and notice pill.
 */
enum class OriginalLook {
    STANDARD, LIQUID_GLASS, PURE_BLACK, OBSIDIAN;

    companion object {
        fun of(amoled: Boolean, obsidian: Boolean, liquidGlass: Boolean = false): OriginalLook = when {
            obsidian -> OBSIDIAN
            liquidGlass -> LIQUID_GLASS
            amoled -> PURE_BLACK
            else -> STANDARD
        }
    }
}

/** Aesthetic choices have no hardware settings and can become profile-scoped independently. */
data class V2AppearancePreferences(
    val visualStyle: VisualStyle = VisualStyle.LIQUID_GLASS,
    val navigationStyle: NavigationStyle = NavigationStyle.FLOATING_SIDEBAR,
    val focusStyle: FocusStyle = FocusStyle.GLINT,
    /** Null follows the look. */
    val glintRing: GlintRing? = GlintRing.PRISM,
    val accentMode: AccentMode = AccentMode.FIXED_THEME,
    val glassTintMode: GlassTintMode = GlassTintMode.NEUTRAL,
    /** The Custom Glass colour, as 0xRRGGBB. */
    val glassTintCustom: Int = DEFAULT_CUSTOM_TINT,
    /** The accent elsewhere in the app takes the Glass colour. */
    val matchAccentToGlass: Boolean = false,
    val settingsBackground: SettingsBackground = SettingsBackground.POSTERS,
    val playerChromeStyle: PlayerChromeStyle = PlayerChromeStyle.INVISIBLE,
    val introAnimationEnabled: Boolean = true,
    val introSoundEnabled: Boolean = true,
    val introStyle: IntroStyle = IntroStyle.ARC_OF_LIGHT,
    /** Arc of light: the coloured glow behind the name. Null follows the look. */
    val introGlowEnabled: Boolean? = null,
    val glassPreset: GlassPreset = GlassPreset.BALANCED,
    val profilePickerPosters: Boolean = true,
    /** Nuvio Original: pop-ups in Obsidian's black glass. */
    val originalObsidian: Boolean = false,
    /** Nuvio Original: pop-ups and the notice pill in Liquid Glass. */
    val originalLiquidGlass: Boolean = false
) {
    companion object {
        const val DEFAULT_CUSTOM_TINT = 0x3A5478
    }

    fun introGlow(pureBlack: Boolean): Boolean = introGlowEnabled ?: !pureBlack

    val glassTransparencyPercent: Int get() = glassPreset.transparencyPercent
    val glassBlurStrengthPercent: Int get() = glassPreset.blurStrengthPercent
}

/** Device-local, excluded from profile sync. Unset installations use Nuvio v2; explicit choices are retained. */
data class DeviceUiPreferences(
    val interfaceExperience: InterfaceExperience = InterfaceExperience.NUVIO_V2,
    val uiScaleMode: UiScaleMode = UiScaleMode.AUTOMATIC,
    val manualUiScalePercent: Int = 100,
    val autoScaleFineTunePercent: Int = 0,
    val visualQualityMode: VisualQualityMode = VisualQualityMode.AUTOMATIC,
    val automaticQualityTier: String? = null,
    val qualityAssessmentKey: String? = null,
    val offscreenStillKey: String? = null,
    val qualityHoldKey: String? = null,
    /** Arc's text in the sizes it had before they grew. */
    val smallerText: Boolean = false
)
