package com.nuvio.tv.ui.theme

import com.nuvio.tv.domain.model.DeviceUiPreferences
import com.nuvio.tv.domain.model.InterfaceExperience
import com.nuvio.tv.ui.v2.appearance.LocalDeviceUiPreferences
import com.nuvio.tv.ui.v2.appearance.LocalResolvedAppearance
import com.nuvio.tv.ui.v2.appearance.LocalUiScaleDecision
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.appearance.ResolvedAppearance
import com.nuvio.tv.ui.v2.appearance.v2Palette
import com.nuvio.tv.ui.v2.scale.UiScaleDecision
import com.nuvio.tv.ui.v2.quality.GlassQualityTokens
import com.nuvio.tv.ui.v2.quality.LocalGlassTokens
import com.nuvio.tv.ui.v2.quality.LocalVisualQuality
import com.nuvio.tv.ui.v2.quality.VisualQualityDecision
import com.nuvio.tv.ui.v2.quality.VisualQualityTier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import com.nuvio.tv.domain.model.AppFont
import com.nuvio.tv.domain.model.AppTheme
import com.nuvio.tv.ui.brand.ArcPalette
import com.nuvio.tv.domain.model.CustomThemeColors
import com.nuvio.tv.domain.model.SettingsUiStyle

data class NuvioExtendedColors(
    val backgroundElevated: Color,
    val backgroundCard: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val focusRing: Color,
    val focusBackground: Color,
    val rating: Color
)

val LocalNuvioColors = staticCompositionLocalOf {
    NuvioColorScheme(ThemeColors.Ocean)
}

val LocalNuvioExtendedColors = staticCompositionLocalOf {
    NuvioExtendedColors(
        backgroundElevated = Color(0xFF1A1A1A),
        backgroundCard = Color(0xFF242424),
        textSecondary = Color(0xFFB3B3B3),
        textTertiary = Color(0xFF808080),
        focusRing = ThemeColors.Ocean.focusRing,
        focusBackground = ThemeColors.Ocean.focusBackground,
        rating = Color(0xFFFFD700)
    )
}

val LocalNuvioTextStyles = staticCompositionLocalOf { NuvioTextStyles }

val LocalAppTheme = staticCompositionLocalOf { AppTheme.SILVER }

val LocalThemePalette = staticCompositionLocalOf { ThemeColors.White }

val LocalArcPalette = staticCompositionLocalOf { ArcPalette.Silver }

val LocalSettingsUiStyle = staticCompositionLocalOf { SettingsUiStyle.CLASSIC }

val LocalNuvioFocusRingStyle = staticCompositionLocalOf {
    createFocusRingStyle(ThemeColors.Ocean)
}

internal fun glassTokensOf(
    quality: VisualQualityDecision,
    playbackActive: Boolean,
    appearance: com.nuvio.tv.domain.model.V2AppearancePreferences?
): GlassQualityTokens {
    val base = GlassQualityTokens.resolve(quality, playbackActive)
    return when (appearance?.visualStyle) {
        com.nuvio.tv.domain.model.VisualStyle.CINEMATIC_GLASS -> base.withBlurStrength(appearance.glassBlurStrengthPercent)
        com.nuvio.tv.domain.model.VisualStyle.LIQUID_GLASS -> base.withBlurStrength(com.nuvio.tv.ui.v2.components.LiquidGlass.BLUR_PERCENT)
        else -> base
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun NuvioTheme(
    appTheme: AppTheme = AppTheme.SILVER,
    appFont: AppFont = AppFont.INTER,
    amoledMode: Boolean = false,
    amoledSurfacesMode: Boolean = false,
    settingsUiStyle: SettingsUiStyle = SettingsUiStyle.CLASSIC,
    customThemeColors: CustomThemeColors = CustomThemeColors.Default,
    uiScalePercent: Int = 100,
    presentation: ResolvedAppearance? = null,
    content: @Composable () -> Unit
) {
    val appearance = presentation?.appearance?.takeIf {
        presentation.device.interfaceExperience == InterfaceExperience.NUVIO_V2
    }
    val originalPalette = remember(appTheme, customThemeColors) {
        ThemeColors.getColorPalette(appTheme, customThemeColors)
    }
    val palette = remember(originalPalette, appearance, appTheme) {
        if (appearance == null) originalPalette else v2Palette(originalPalette, appearance, appTheme)
    }
    val quality = presentation?.quality ?: VisualQualityDecision(VisualQualityTier.PERFORMANCE, "Not assessed", false)
    val glassTokens = remember(quality, presentation?.playbackActive, appearance?.visualStyle, appearance?.glassBlurStrengthPercent) {
        glassTokensOf(quality, presentation?.playbackActive == true, appearance)
    }
    val focusRingStyle = remember(palette) { createFocusRingStyle(palette) }
    val arcPalette = remember(appTheme, customThemeColors) { ArcPalette.forTheme(appTheme, customThemeColors) }
    // This identity-valued static local otherwise invalidates the whole destination
    // when unrelated Activity state (for example playback ownership) changes.
    val colorScheme = remember(palette, amoledMode, amoledSurfacesMode, appearance != null) { NuvioColorScheme(
        palette = palette,
        amoledMode = appearance == null && amoledMode,
        amoledSurfacesMode = appearance == null && amoledSurfacesMode,
        glassPresentation = appearance != null
    ) }
    val arc = appearance != null
    val smallerText = arc && presentation?.device?.smallerText == true
    val typography = remember(appFont, arc, smallerText) {
        getFontFamily(appFont).let {
            if (smallerText) buildSmallerArcTypography(it) else if (arc) buildArcTypography(it) else buildNuvioTypography(it)
        }
    }
    val textStyles = remember(typography, arc, smallerText) { buildNuvioTextStyles(typography, arc, smallerText) }

    val materialColorScheme = darkColorScheme(
        primary = colorScheme.Primary,
        onPrimary = colorScheme.OnPrimary,
        secondary = colorScheme.Secondary,
        onSecondary = colorScheme.OnSecondary,
        background = colorScheme.Background,
        surface = colorScheme.Surface,
        surfaceVariant = colorScheme.SurfaceVariant,
        onBackground = colorScheme.TextPrimary,
        onSurface = colorScheme.TextPrimary,
        onSurfaceVariant = colorScheme.TextSecondary,
        error = colorScheme.Error
    )

    val extendedColors = NuvioExtendedColors(
        backgroundElevated = colorScheme.BackgroundElevated,
        backgroundCard = colorScheme.BackgroundCard,
        textSecondary = colorScheme.TextSecondary,
        textTertiary = colorScheme.TextTertiary,
        focusRing = colorScheme.FocusRing,
        focusBackground = colorScheme.FocusBackground,
        rating = colorScheme.Rating
    )

    // Nuvio Original's Obsidian switch: decode the stone now, so the first pop-up does not show it late.
    val originalStone = presentation?.appearance?.originalObsidian == true
    if (appearance == null && originalStone) com.nuvio.tv.ui.v2.components.ObsidianGlass.stoneTile(androidx.compose.ui.platform.LocalContext.current)
    val appWideLook = com.nuvio.tv.ui.v2.rememberAppWideLook()
    CompositionLocalProvider(
        com.nuvio.tv.ui.v2.LocalAppWideLook provides appWideLook,
        com.nuvio.tv.ui.v2.components.LocalPopupGlassBackdrop provides remember { com.nuvio.tv.ui.v2.components.PopupGlassBackdrop() },
        com.nuvio.tv.ui.v2.components.LocalGlassBackdrop provides remember { dev.chrisbanes.haze.HazeState() },
        com.nuvio.tv.ui.v2.components.LocalPageRimStill provides remember { androidx.compose.runtime.mutableStateOf<com.nuvio.tv.ui.v2.components.BackdropStill?>(null) },
        LocalV2Appearance provides appearance,
        LocalVisualQuality provides quality,
        LocalGlassTokens provides glassTokens,
        LocalDeviceUiPreferences provides (presentation?.device ?: DeviceUiPreferences()),
        LocalResolvedAppearance provides presentation,
        LocalUiScaleDecision provides (presentation?.uiScale ?: UiScaleDecision(uiScalePercent, "Nuvio Original")),
        LocalNuvioColors provides colorScheme,
        LocalNuvioExtendedColors provides extendedColors,
        LocalNuvioTextStyles provides textStyles,
        LocalSmallerArcText provides smallerText,
        LocalAppTheme provides appTheme,
        LocalThemePalette provides palette,
        LocalArcPalette provides arcPalette,
        LocalSettingsUiStyle provides if (appearance != null) SettingsUiStyle.ZEN else settingsUiStyle,
        LocalNuvioFocusRingStyle provides focusRingStyle
    ) {
        val baseDensity = LocalDensity.current
        val scaledDensity = remember(baseDensity, uiScalePercent) {
            Density(
                density = baseDensity.density * (uiScalePercent / 100f),
                fontScale = baseDensity.fontScale
            )
        }
        CompositionLocalProvider(LocalDensity provides scaledDensity) {
            MaterialTheme(
                colorScheme = materialColorScheme,
                typography = typography,
                content = { com.nuvio.tv.ui.v2.components.PopupGlassSource(content) }
            )
        }
    }
}

object NuvioTheme {
    val palette: ThemeColorPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalThemePalette.current

    val colors: NuvioColorScheme
        @Composable
        @ReadOnlyComposable
        get() = LocalNuvioColors.current

    val extendedColors: NuvioExtendedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalNuvioExtendedColors.current

    val textStyles: NuvioTextStyleTokens
        @Composable
        @ReadOnlyComposable
        get() = LocalNuvioTextStyles.current

    val spacing: NuvioSpacingTokens
        get() = NuvioSpacing.tokens

    val radii: NuvioRadiusTokens
        get() = NuvioRadii.tokens

    val shapes: NuvioShapeTokens
        get() = NuvioShapes.tokens

    val sizes: NuvioSizeTokens
        get() = NuvioSizes.tokens

    val strokes: NuvioStrokeTokens
        get() = NuvioStrokes.tokens

    val elevations: NuvioElevationTokens
        get() = NuvioElevations.tokens

    val effects: NuvioEffectTokens
        get() = NuvioEffects.tokens

    val motion: NuvioMotionTokens
        get() = NuvioMotion.tokens

    val focus: NuvioFocusTokens
        get() = NuvioFocus.tokens

    val focusRing: NuvioFocusRingStyle
        @Composable
        @ReadOnlyComposable
        get() = LocalNuvioFocusRingStyle.current

    val layout: NuvioLayoutTokens
        get() = NuvioLayout.tokens

    val media: NuvioMediaTokens
        get() = NuvioMedia.tokens

    val components: NuvioComponentTokens
        get() = NuvioComponents.tokens

    val currentTheme: AppTheme
        @Composable
        @ReadOnlyComposable
        get() = LocalAppTheme.current

    val arcPalette: ArcPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalArcPalette.current

    val settingsUiStyle: SettingsUiStyle
        @Composable
        @ReadOnlyComposable
        get() = LocalSettingsUiStyle.current
}
