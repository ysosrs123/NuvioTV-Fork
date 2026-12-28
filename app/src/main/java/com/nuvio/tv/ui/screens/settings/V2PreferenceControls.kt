@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.ui.theme.NuvioTheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.data.local.DeviceUiPreferenceStore
import com.nuvio.tv.data.local.V2AppearancePreferenceStore
import com.nuvio.tv.domain.model.InterfaceExperience
import com.nuvio.tv.domain.model.GlassPreset
import com.nuvio.tv.domain.model.GlassTintMode
import com.nuvio.tv.domain.model.NavigationStyle
import com.nuvio.tv.domain.model.PlayerChromeStyle
import com.nuvio.tv.domain.model.IntroStyle
import com.nuvio.tv.domain.model.SettingsBackground
import com.nuvio.tv.domain.model.FocusStyle
import com.nuvio.tv.domain.model.UiScaleMode
import com.nuvio.tv.domain.model.V2AppearancePreferences
import com.nuvio.tv.domain.model.VisualStyle
import com.nuvio.tv.domain.model.VisualQualityMode
import com.nuvio.tv.ui.v2.appearance.LocalDeviceUiPreferences
import com.nuvio.tv.ui.v2.appearance.LocalUiScaleDecision
import com.nuvio.tv.ui.v2.quality.LocalVisualQuality
import com.nuvio.tv.ui.v2.quality.VisualQualityTier
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.components.ArcLook
import com.nuvio.tv.ui.v2.components.arcLook
import kotlinx.coroutines.launch

internal enum class V2PreferencePart { EXPERIENCE, QUALITY, SCALE }

/** The Glint ring row's first choice: the look's own ring. */
private object GlintFollowsLook

/** One group card per part, so the Appearance page can give each its own lazy item. */
@Composable
internal fun V2PreferenceControls(part: V2PreferencePart, initialFocusRequester: FocusRequester? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val device = LocalDeviceUiPreferences.current
    val appearance = LocalV2Appearance.current
    if (part == V2PreferencePart.EXPERIENCE) SettingsGroupCard(title = stringResource(R.string.v2_experience_title)) {
        V2ChoiceRow(
            title = stringResource(R.string.v2_experience_title),
            subtitle = stringResource(R.string.v2_experience_subtitle),
            initialFocusRequester = initialFocusRequester,
            selected = device.interfaceExperience,
            options = listOf(
                InterfaceExperience.NUVIO_V2 to stringResource(R.string.v2_experience_v2),
                InterfaceExperience.ORIGINAL_NUVIO to stringResource(R.string.v2_experience_original)
            ),
            onSelect = { value ->
                DeviceUiPreferenceStore.update(context) { it.copy(interfaceExperience = value) }
            }
        )
        // The intro plays in both interfaces, so its rows read the stored appearance when the Arc one is not in use.
        val stored by remember { V2AppearancePreferenceStore.flow(context) }.collectAsState(initial = null)
        val intro = appearance ?: stored
        if (intro != null) {
            SettingsToggleRow(
                title = stringResource(R.string.v2_intro_animation_title),
                subtitle = stringResource(R.string.v2_intro_animation_subtitle),
                checked = intro.introAnimationEnabled,
                onToggle = { scope.launch {
                    V2AppearancePreferenceStore.update(context) { it.copy(introAnimationEnabled = !it.introAnimationEnabled) }
                } }
            )
            if (intro.introAnimationEnabled) {
                V2ChoiceRow(
                    title = stringResource(R.string.v2_intro_style_title),
                    subtitle = stringResource(R.string.v2_intro_style_subtitle),
                    selected = intro.introStyle,
                    options = listOf(
                        IntroStyle.ARC_OF_LIGHT to stringResource(R.string.v2_intro_style_arc_of_light),
                        IntroStyle.IGNITION to stringResource(R.string.v2_intro_style_ignition)
                    ),
                    onSelect = { value ->
                        V2AppearancePreferenceStore.update(context) { it.copy(introStyle = value) }
                    }
                )
                if (intro.introStyle == IntroStyle.ARC_OF_LIGHT) {
                    val glowOn = intro.introGlow(arcLook() == ArcLook.PURE_BLACK)
                    SettingsToggleRow(
                        title = stringResource(R.string.v2_intro_glow_title),
                        subtitle = stringResource(R.string.v2_intro_glow_subtitle),
                        checked = glowOn,
                        onToggle = { scope.launch {
                            V2AppearancePreferenceStore.update(context) { it.copy(introGlowEnabled = !glowOn) }
                        } }
                    )
                }
                SettingsToggleRow(
                    title = stringResource(R.string.v2_intro_sound_title),
                    subtitle = stringResource(R.string.v2_intro_sound_subtitle),
                    checked = intro.introSoundEnabled,
                    onToggle = { scope.launch {
                        V2AppearancePreferenceStore.update(context) { it.copy(introSoundEnabled = !it.introSoundEnabled) }
                    } }
                )
            }
        }
        if (appearance != null) {
            V2ChoiceRow(
                title = stringResource(R.string.v2_look_title),
                selected = appearance.visualStyle,
                options = listOf(
                    VisualStyle.CINEMATIC_GLASS to stringResource(R.string.v2_style_frosted),
                    VisualStyle.LIQUID_GLASS to stringResource(R.string.v2_style_liquid),
                    VisualStyle.PURE_BLACK to stringResource(R.string.v2_style_black),
                    VisualStyle.OBSIDIAN to stringResource(R.string.v2_style_obsidian)
                ),
                onSelect = { value ->
                    V2AppearancePreferenceStore.update(context) { it.copy(visualStyle = value) }
                }
            )
            V2ChoiceRow(
                title = stringResource(R.string.v2_focus_style_title),
                selected = appearance.focusStyle,
                options = listOf(
                    FocusStyle.OUTLINE to stringResource(R.string.v2_focus_outline),
                    FocusStyle.GLOW to stringResource(R.string.v2_focus_glow),
                    FocusStyle.GLINT to stringResource(R.string.v2_focus_glint)
                ),
                onSelect = { value ->
                    V2AppearancePreferenceStore.update(context) { it.copy(focusStyle = value) }
                }
            )
            if (appearance.visualStyle.isGlass || appearance.focusStyle == FocusStyle.GLINT) {
                SettingsFoldRow(SettingsFold.FINE_TUNE_LOOK) {
                    if (appearance.visualStyle == VisualStyle.CINEMATIC_GLASS) {
                        V2ChoiceRow(
                            title = stringResource(R.string.v2_frost_title),
                            subtitle = stringResource(if (LocalVisualQuality.current.supportsLiveBlur &&
                                LocalVisualQuality.current.tier != VisualQualityTier.PERFORMANCE)
                                R.string.v2_frost_hint else R.string.v2_frost_hint_no_blur),
                            selected = appearance.glassPreset,
                            options = listOf(
                                GlassPreset.CLEAR to stringResource(R.string.v2_glass_clear),
                                GlassPreset.LIGHT_FROST to stringResource(R.string.v2_glass_light_frost),
                                GlassPreset.BALANCED to stringResource(R.string.v2_glass_balanced),
                                GlassPreset.FROSTED to stringResource(R.string.v2_glass_frosted)
                            ),
                            onSelect = { value -> V2AppearancePreferenceStore.update(context) { it.copy(glassPreset = value) } }
                        )
                    }
                    if (appearance.visualStyle.isGlass) GlassColourRows(appearance, matchAccent = true)
                    if (appearance.focusStyle == FocusStyle.GLINT) {
                        V2ChoiceRow(
                            title = stringResource(R.string.v2_glint_ring_title),
                            selected = appearance.glintRing ?: GlintFollowsLook,
                            options = listOf(
                                GlintFollowsLook to stringResource(R.string.v2_page_background_look),
                                com.nuvio.tv.domain.model.GlintRing.FROST to stringResource(R.string.v2_glint_frost),
                                com.nuvio.tv.domain.model.GlintRing.LIQUID to stringResource(R.string.v2_glint_liquid),
                                com.nuvio.tv.domain.model.GlintRing.STREAK to stringResource(R.string.v2_glint_streak),
                                com.nuvio.tv.domain.model.GlintRing.PRISM to stringResource(R.string.v2_glint_prism)
                            ),
                            onSelect = { value ->
                                V2AppearancePreferenceStore.update(context) {
                                    it.copy(glintRing = value as? com.nuvio.tv.domain.model.GlintRing)
                                }
                            }
                        )
                    }
                }
            }
            V2ChoiceRow(
                title = stringResource(R.string.v2_settings_background),
                subtitle = stringResource(R.string.v2_page_background_help),
                selected = appearance.settingsBackground,
                options = listOf(
                    SettingsBackground.STYLE_DEFAULT to stringResource(R.string.v2_page_background_look),
                    SettingsBackground.HERO to stringResource(R.string.v2_page_background_artwork),
                    SettingsBackground.POSTERS to stringResource(R.string.v2_page_background_posters),
                    SettingsBackground.PLAIN to stringResource(R.string.v2_page_background_plain)
                ),
                onSelect = { value -> V2AppearancePreferenceStore.update(context) { it.copy(settingsBackground = value) } }
            )
            V2ChoiceRow(
                title = stringResource(R.string.v2_navigation_title),
                selected = appearance.navigationStyle,
                options = listOf(
                    NavigationStyle.FLOATING_SIDEBAR to stringResource(R.string.v2_navigation_sidebar),
                    NavigationStyle.TOP_NAVIGATION to stringResource(R.string.v2_navigation_top)
                ),
                onSelect = { value ->
                    V2AppearancePreferenceStore.update(context) { it.copy(navigationStyle = value) }
                }
            )
            V2ChoiceRow(
                title = stringResource(R.string.v2_player_chrome),
                selected = appearance.playerChromeStyle,
                options = listOf(
                    PlayerChromeStyle.CONTROL_DECK to stringResource(R.string.v2_player_deck),
                    PlayerChromeStyle.INVISIBLE to stringResource(R.string.v2_player_invisible)
                ),
                onSelect = { value ->
                    V2AppearancePreferenceStore.update(context) { it.copy(playerChromeStyle = value) }
                }
            )
            SettingsToggleRow(
                title = stringResource(R.string.profile_picker_posters_title),
                subtitle = stringResource(R.string.profile_picker_posters_subtitle),
                checked = appearance.profilePickerPosters,
                onToggle = { scope.launch {
                    V2AppearancePreferenceStore.update(context) { it.copy(profilePickerPosters = !it.profilePickerPosters) }
                } }
            )
        }
    }
    if (appearance != null && part == V2PreferencePart.QUALITY) {
        SettingsGroupCard(title = stringResource(R.string.v2_quality_title)) {
            V2ChoiceRow(
                title = stringResource(R.string.v2_quality_title),
                subtitle = stringResource(R.string.v2_quality_subtitle),
                selected = device.visualQualityMode,
                options = listOf(
                    VisualQualityMode.AUTOMATIC to stringResource(R.string.v2_scale_automatic),
                    VisualQualityMode.PERFORMANCE to stringResource(R.string.v2_quality_performance),
                    VisualQualityMode.ENHANCED to stringResource(R.string.v2_quality_enhanced),
                    VisualQualityMode.MAXIMUM to stringResource(R.string.v2_quality_maximum)
                ),
                onSelect = { value ->
                    DeviceUiPreferenceStore.update(context) { it.copy(visualQualityMode = value) }
                }
            )
        }
    }
    if (appearance != null && part == V2PreferencePart.SCALE) {
        SettingsGroupCard(title = stringResource(R.string.ui_scale_title)) {
            V2ChoiceRow(
                title = stringResource(R.string.ui_scale_title),
                subtitle = stringResource(R.string.v2_scale_resolved, LocalUiScaleDecision.current.percent),
                selected = device.uiScaleMode,
                options = listOf(
                    UiScaleMode.AUTOMATIC to stringResource(R.string.v2_scale_automatic),
                    UiScaleMode.MANUAL to stringResource(R.string.v2_scale_manual)
                ),
                onSelect = { value ->
                    DeviceUiPreferenceStore.update(context) { it.copy(uiScaleMode = value) }
                }
            )
            if (device.uiScaleMode == UiScaleMode.AUTOMATIC) {
                SliderSettingsItem(
                    title = stringResource(R.string.v2_scale_fine_tune),
                    value = device.autoScaleFineTunePercent,
                    valueText = "${device.autoScaleFineTunePercent}%",
                    minValue = -10, maxValue = 10, step = 2,
                    modifier = Modifier.staysInViewWhenScaled(),
                    onValueChange = { value -> scope.launch {
                        DeviceUiPreferenceStore.update(context) { it.copy(autoScaleFineTunePercent = value) }
                    } },
                    onFocused = {}
                )
            } else {
                SliderSettingsItem(
                    title = stringResource(R.string.ui_scale_title),
                    value = device.manualUiScalePercent,
                    valueText = "${device.manualUiScalePercent}%",
                    minValue = 75, maxValue = 115, step = 5,
                    modifier = Modifier.staysInViewWhenScaled(),
                    onValueChange = { value -> scope.launch {
                        DeviceUiPreferenceStore.update(context) { it.copy(manualUiScalePercent = value) }
                    } },
                    onFocused = {}
                )
            }
            V2ChoiceRow(
                title = stringResource(R.string.arc_text_size_title),
                subtitle = stringResource(R.string.arc_text_size_subtitle),
                selected = device.smallerText,
                options = listOf(
                    false to stringResource(R.string.arc_text_size_normal),
                    true to stringResource(R.string.arc_text_size_smaller)
                ),
                onSelect = { value ->
                    DeviceUiPreferenceStore.update(context) { it.copy(smallerText = value) }
                }
            )
        }
    }
}

/**
 * The Glass colour row, its Custom picker and, where the accent follows it, "Match the accent to the glass". Arc and
 * Nuvio Original's Liquid Glass share it and the stored choice.
 */
@Composable
internal fun GlassColourRows(appearance: V2AppearancePreferences, matchAccent: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var editCustomTint by remember { mutableStateOf(false) }
    V2ChoiceRow(
        title = stringResource(R.string.v2_glass_colour_title),
        selected = appearance.glassTintMode,
        options = glassColourOptions(),
        valueDot = glassColourDot(appearance.glassTintMode, appearance.glassTintCustom, NuvioTheme.colors.Secondary),
        subtitle = if (appearance.glassTintMode == GlassTintMode.FROM_ARTWORK) {
            stringResource(R.string.v2_glass_colour_artwork_subtitle)
        } else null,
        onSelect = { value ->
            V2AppearancePreferenceStore.update(context) { it.copy(glassTintMode = value) }
            if (value == GlassTintMode.CUSTOM) editCustomTint = true
        }
    )
    if (matchAccent && appearance.glassTintMode.ownColour) {
        SettingsToggleRow(
            title = stringResource(R.string.v2_glass_match_accent_title),
            subtitle = stringResource(R.string.v2_glass_match_accent_subtitle),
            checked = appearance.matchAccentToGlass,
            onToggle = { scope.launch {
                V2AppearancePreferenceStore.update(context) { it.copy(matchAccentToGlass = !it.matchAccentToGlass) }
            } }
        )
    }
    if (editCustomTint) {
        val custom = appearance.glassTintCustom
        CustomThemeDialog(
            initialColors = com.nuvio.tv.domain.model.CustomThemeColors(custom, custom, custom),
            allowGradient = false,
            onSave = { colors ->
                editCustomTint = false
                scope.launch {
                    V2AppearancePreferenceStore.update(context) { it.copy(glassTintCustom = colors.first) }
                }
            },
            onDismiss = { editCustomTint = false }
        )
    }
}

/** Clear has no colour, and From the artwork has none to show here. */
internal fun glassColourDot(
    mode: GlassTintMode,
    custom: Int,
    accent: androidx.compose.ui.graphics.Color
): androidx.compose.ui.graphics.Color? =
    if (mode == GlassTintMode.ACCENT) accent else com.nuvio.tv.ui.v2.appearance.LiquidTint.ownColour(mode, custom)

/** Every Glass colour in the order the row lists them: Clear, the accent, the muted tints, From the artwork, Custom. */
@Composable
private fun glassColourOptions(): List<Pair<GlassTintMode, String>> = listOf(
    GlassTintMode.NEUTRAL to stringResource(R.string.v2_glass_colour_picture),
    GlassTintMode.ACCENT to stringResource(R.string.v2_glass_colour_accent),
    GlassTintMode.BLACK to stringResource(R.string.v2_glass_colour_black),
    GlassTintMode.SLATE to stringResource(R.string.v2_glass_colour_slate),
    GlassTintMode.MIDNIGHT to stringResource(R.string.v2_glass_colour_midnight),
    GlassTintMode.OCEAN to stringResource(R.string.v2_glass_colour_ocean),
    GlassTintMode.EMERALD to stringResource(R.string.v2_glass_colour_emerald),
    GlassTintMode.AMBER to stringResource(R.string.v2_glass_colour_amber),
    GlassTintMode.COPPER to stringResource(R.string.v2_glass_colour_copper),
    GlassTintMode.RUBY to stringResource(R.string.v2_glass_colour_ruby),
    GlassTintMode.ROSE to stringResource(R.string.v2_glass_colour_rose),
    GlassTintMode.AMETHYST to stringResource(R.string.v2_glass_colour_amethyst),
    GlassTintMode.ICE to stringResource(R.string.v2_glass_colour_ice),
    GlassTintMode.FROM_ARTWORK to stringResource(R.string.v2_colour_from_artwork),
    GlassTintMode.CUSTOM to stringResource(R.string.v2_glass_colour_custom)
)

@Composable
internal fun <T> V2ChoiceRow(
    title: String,
    selected: T,
    options: List<Pair<T, String>>,
    onSelect: suspend (T) -> Unit,
    subtitle: String? = null,
    initialFocusRequester: FocusRequester? = null,
    valueDot: androidx.compose.ui.graphics.Color? = null
) {
    val scope = rememberCoroutineScope()
    if (selected is VisualStyle || selected is NavigationStyle || selected is FocusStyle ||
        selected is PlayerChromeStyle) {
        V2VisualOptions(title, selected, options) { value -> scope.launch { onSelect(value) } }
        return
    }
    var open by remember { mutableStateOf(false) }
    val fallbackFocus = remember { FocusRequester() }
    val rowFocus = initialFocusRequester ?: fallbackFocus
    val rowVisibility = remember { BringIntoViewRequester() }
    val dismiss: () -> Unit = {
        open = false
        scope.launch {
            repeat(2) { withFrameNanos { } }
            runCatching { rowFocus.requestFocus() }
            // Density changes can retain focus while moving its row outside the
            // scrolled viewport. Reposition after the updated layout has settled.
            repeat(2) { withFrameNanos { } }
            rowVisibility.bringIntoView()
        }
    }
    SettingsActionRow(
        title = title,
        subtitle = subtitle,
        modifier = Modifier.bringIntoViewRequester(rowVisibility).focusRequester(rowFocus),
        value = options.firstOrNull { it.first == selected }?.second,
        valueDot = valueDot,
        onClick = { open = true }
    )
    if (open) {
        SettingsSingleChoiceDialog(
            title = title,
            options = options.map { SettingsPickerOption(it.first, it.second) },
            selectedValue = selected,
            onOptionSelected = { value -> scope.launch { onSelect(value); dismiss() } },
            onDismiss = dismiss
        )
    }
}
