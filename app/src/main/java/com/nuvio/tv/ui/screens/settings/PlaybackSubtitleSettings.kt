package com.nuvio.tv.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.data.local.AVAILABLE_SUBTITLE_LANGUAGES
import com.nuvio.tv.data.local.LibassRenderScale
import com.nuvio.tv.data.local.LibassRenderMode
import com.nuvio.tv.data.local.PlayerPreference
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.MAX_SUBTITLE_SHADOW_OPACITY
import com.nuvio.tv.data.local.MIN_SUBTITLE_SHADOW_OPACITY
import com.nuvio.tv.data.local.MAX_SUBTITLE_SHADOW_SIZE
import com.nuvio.tv.data.local.MIN_SUBTITLE_SHADOW_SIZE
import com.nuvio.tv.data.local.SubtitleOutlineSize
import com.nuvio.tv.data.local.SubtitleLanguageOption
import com.nuvio.tv.data.local.SubtitleStyleSettings
import com.nuvio.tv.data.local.displayName
import com.nuvio.tv.ui.theme.NuvioPrimitives

private val subtitleColors = listOf(
    Color.White,
    Color(0xFFD9D9D9),
    Color.Yellow,
    Color.Cyan,
    Color.Green,
    Color.Magenta,
    Color(0xFFFF6B6B),
    Color(0xFFFFA500),
    Color(0xFF90EE90)
)

private val subtitleBackgroundColors = listOf(
    Color.Transparent,
    Color.Black,
    Color(0x80000000),
    NuvioPrimitives.neutral900,
    NuvioPrimitives.neutral800
)

private val subtitleOutlineColors = listOf(
    Color.Black,
    NuvioPrimitives.neutral900,
    NuvioPrimitives.neutral750,
    Color.White
)

@Composable
internal fun PlaybackSubtitlesSection(
    settings: PlayerSettings,
    onUpdate: PlaybackSettingsUpdate,
    onOpenDialog: (PlaybackDialog) -> Unit
) {
    val style = settings.subtitleStyle
    val enabled = settings.playerPreference != PlayerPreference.EXTERNAL
    val languageSelectionEnabled = enabled || settings.externalPlayerForwardSubtitles
    var showFontPicker by remember { mutableStateOf(false) }
    var showOutlinePicker by remember { mutableStateOf(false) }
    SettingsActionRow(
        title = stringResource(R.string.sub_preferred_lang),
        subtitle = null,
        value = subtitleLanguageLabel(style),
        enabled = languageSelectionEnabled,
        onClick = { onOpenDialog(PlaybackDialog.SUBTITLE_LANGUAGE) }
    )
    SettingsActionRow(
        title = stringResource(R.string.sub_secondary_lang),
        subtitle = null,
        value = style.secondaryPreferredLanguage
            ?.let { code -> AVAILABLE_SUBTITLE_LANGUAGES.find { it.code == code }?.displayName }
            ?: stringResource(R.string.sub_not_set),
        enabled = languageSelectionEnabled,
        onClick = { onOpenDialog(PlaybackDialog.SECONDARY_SUBTITLE_LANGUAGE) }
    )
    SettingsActionRow(
        title = stringResource(R.string.sub_tertiary_lang),
        subtitle = null,
        value = style.tertiaryPreferredLanguage
            ?.let { code -> AVAILABLE_SUBTITLE_LANGUAGES.find { it.code == code }?.displayName }
            ?: stringResource(R.string.sub_not_set),
        enabled = languageSelectionEnabled,
        onClick = { onOpenDialog(PlaybackDialog.TERTIARY_SUBTITLE_LANGUAGE) }
    )
    SettingsToggleRow(
        title = stringResource(R.string.sub_use_forced_subtitles),
        subtitle = stringResource(R.string.sub_use_forced_subtitles_desc),
        checked = style.useForcedSubtitles,
        onToggle = { onUpdate { setUseForcedSubtitles(!style.useForcedSubtitles) } },
        enabled = enabled
    )
    SettingsToggleRow(
        title = stringResource(R.string.sub_show_only_preferred_languages),
        subtitle = stringResource(
            if (style.hasPreferredSubtitleLanguage) {
                R.string.sub_show_only_preferred_languages_desc
            } else {
                R.string.sub_show_only_preferred_languages_needs_language
            }
        ),
        checked = style.filtersToPreferredLanguages,
        onToggle = { onUpdate { setSubtitleShowOnlyPreferredLanguages(!style.filtersToPreferredLanguages) } },
        enabled = enabled && style.hasPreferredSubtitleLanguage
    )
    SettingsActionRow(
        title = stringResource(R.string.settings_sound_words),
        subtitle = stringResource(R.string.settings_sound_words_sub),
        value = stringResource(soundWordsLabel(soundWords(style))),
        enabled = enabled,
        onClick = { onOpenDialog(PlaybackDialog.SOUND_WORDS) }
    )
    SettingsActionRow(
        title = stringResource(R.string.sub_addon_subtitles),
        subtitle = stringResource(R.string.sub_addon_subtitles_desc),
        value = stringResource(addonSubtitlesLabel(addonSubtitles(settings))),
        enabled = enabled,
        onClick = { onOpenDialog(PlaybackDialog.ADDON_SUBTITLES) }
    )
    SliderSettingsItem(
        title = stringResource(R.string.sub_size),
        value = style.size,
        valueText = "${style.size}%",
        minValue = 50,
        maxValue = 200,
        step = 5,
        onValueChange = { size -> onUpdate { setSubtitleSize(size) } },
        enabled = enabled
    )
    SettingsFoldRow(SettingsFold.SUBTITLE_LOOK, state = subtitleFontLabel(style)) {
        SubtitleStylePreview(style = style)
        SettingsActionRow(
            title = stringResource(R.string.subtitle_font_family),
            subtitle = if (subtitleImportedFontMissing(style)) stringResource(R.string.sub_font_missing) else null,
            value = subtitleFontLabel(style),
            enabled = enabled,
            onClick = { showFontPicker = true }
        )
        if (showFontPicker && enabled) {
            SubtitleFontDialog(
                selected = style.font,
                selectedImportedId = style.importedFontId,
                onSelected = { font -> onUpdate { setSubtitleFont(font) } },
                onSelectedImported = { id -> onUpdate { setSubtitleImportedFont(id) } },
                onDismiss = { showFontPicker = false }
            )
        }
        SliderSettingsItem(
            title = stringResource(R.string.subtitle_style_ass_size),
            subtitle = stringResource(R.string.subtitle_style_ass_size_sub),
            value = style.assSize,
            valueText = "${style.assSize}%",
            minValue = 50,
            maxValue = 200,
            step = 5,
            onValueChange = { size -> onUpdate { setSubtitleAssSize(size) } },
            enabled = enabled
        )
        SliderSettingsItem(
            title = stringResource(R.string.sub_vertical_offset),
            value = style.verticalOffset,
            valueText = "${style.verticalOffset}%",
            minValue = -20,
            maxValue = 50,
            step = 1,
            onValueChange = { offset -> onUpdate { setSubtitleVerticalOffset(offset) } },
            enabled = enabled
        )
        SettingsToggleRow(
            title = stringResource(R.string.sub_bold),
            subtitle = stringResource(R.string.sub_bold_sub),
            checked = style.bold,
            onToggle = { onUpdate { setSubtitleBold(!style.bold) } },
            enabled = enabled
        )
        ColorSettingsItem(
            title = stringResource(R.string.sub_text_color),
            currentColor = Color(style.textColor),
            onClick = { onOpenDialog(PlaybackDialog.SUBTITLE_TEXT_COLOR) },
            enabled = enabled
        )
        ColorSettingsItem(
            title = stringResource(R.string.sub_bg_color),
            currentColor = Color(style.backgroundColor),
            showTransparent = style.backgroundColor == Color.Transparent.toArgb(),
            onClick = { onOpenDialog(PlaybackDialog.SUBTITLE_BACKGROUND_COLOR) },
            enabled = enabled
        )
        SettingsActionRow(
            title = stringResource(R.string.subtitle_style_outline),
            subtitle = stringResource(R.string.subtitle_outline_sub),
            value = subtitleOutlineSizeName(style.effectiveOutlineSize),
            enabled = enabled,
            onClick = { showOutlinePicker = true }
        )
        if (showOutlinePicker && enabled) {
            SubtitleOutlineSizeDialog(style.effectiveOutlineSize, { size -> onUpdate { setSubtitleOutlineSize(size) } }) {
                showOutlinePicker = false
            }
        }
        if (style.effectiveOutlineSize != SubtitleOutlineSize.OFF) {
            ColorSettingsItem(
                title = stringResource(R.string.sub_outline_color),
                currentColor = Color(style.outlineColor),
                onClick = { onOpenDialog(PlaybackDialog.SUBTITLE_OUTLINE_COLOR) },
                enabled = enabled
            )
        }
        SettingsToggleRow(
            title = stringResource(R.string.subtitle_shadow),
            subtitle = stringResource(R.string.subtitle_shadow_sub),
            checked = style.effectiveShadowEnabled,
            onToggle = { onUpdate { setSubtitleShadowEnabled(!style.effectiveShadowEnabled) } },
            enabled = enabled
        )
        if (style.effectiveShadowEnabled) {
            SliderSettingsItem(
                title = stringResource(R.string.subtitle_shadow_opacity),
                value = style.shadowOpacity,
                valueText = "${style.shadowOpacity}%",
                minValue = MIN_SUBTITLE_SHADOW_OPACITY,
                maxValue = MAX_SUBTITLE_SHADOW_OPACITY,
                step = 10,
                onValueChange = { opacity -> onUpdate { setSubtitleShadowOpacity(opacity) } },
                enabled = enabled
            )
            SliderSettingsItem(
                title = stringResource(R.string.sub_shadow_size),
                subtitle = stringResource(R.string.subtitle_shadow_size_sub),
                value = style.shadowSize,
                valueText = style.shadowSize.toString(),
                minValue = MIN_SUBTITLE_SHADOW_SIZE,
                maxValue = MAX_SUBTITLE_SHADOW_SIZE,
                step = 1,
                onValueChange = { size -> onUpdate { setSubtitleShadowSize(size) } },
                enabled = enabled
            )
        }
        SettingsToggleRow(
            title = stringResource(R.string.sub_hdr_style),
            subtitle = stringResource(R.string.sub_hdr_style_sub),
            checked = style.hdrStyleEnabled,
            onToggle = { onUpdate { setSubtitleHdrStyleEnabled(!style.hdrStyleEnabled) } },
            enabled = enabled
        )
        if (style.hdrStyleEnabled) {
            ColorSettingsItem(
                title = stringResource(R.string.sub_hdr_text_color),
                currentColor = Color(style.hdrTextColor),
                onClick = { onOpenDialog(PlaybackDialog.SUBTITLE_HDR_TEXT_COLOR) },
                enabled = enabled
            )
            SliderSettingsItem(
                title = stringResource(R.string.sub_hdr_brightness),
                value = style.hdrBrightness,
                valueText = "${style.hdrBrightness}%",
                minValue = SubtitleStyleSettings.HDR_BRIGHTNESS_MIN,
                maxValue = SubtitleStyleSettings.HDR_BRIGHTNESS_MAX,
                step = 5,
                onValueChange = { brightness -> onUpdate { setSubtitleHdrBrightness(brightness) } },
                enabled = enabled
            )
        }
    }
    SettingsFoldRow(SettingsFold.SUBTITLE_TIMING) {
        autoSyncSettingsItems(enabled = enabled) // AutoSync hook
        audioSyncSettingsItems(enabled = enabled)
    }
    aiSubtitleSettingsItems(enabled = enabled)
    SettingsFoldRow(SettingsFold.MORE_SUBTITLES, changed = settings.useLibass != PlayerSettings().useLibass) {
        speechSubtitleSettingsItems(enabled = enabled)
        SettingsToggleRow(
            title = stringResource(R.string.sub_libass),
            subtitle = stringResource(R.string.sub_libass_sub),
            checked = settings.useLibass,
            onToggle = { onUpdate { setUseLibass(!settings.useLibass) } },
            enabled = enabled
        )
    }
}

@Composable
internal fun subtitleLanguageLabel(style: SubtitleStyleSettings): String = when {
    style.preferredLanguage == "none" -> stringResource(R.string.action_none)
    style.isPreferredLanguageSystemDefault -> stringResource(R.string.appearance_language_system)
    else -> AVAILABLE_SUBTITLE_LANGUAGES.find { it.code == style.preferredLanguage }?.displayName
        ?: stringResource(R.string.appearance_language_system)
}

@Composable
internal fun libassRenderModeLabel(mode: LibassRenderMode): String = when (mode) {
    LibassRenderMode.VIDEO_EFFECT -> stringResource(R.string.sub_libass_render_mode_video_effect)
    LibassRenderMode.OVERLAY -> stringResource(R.string.sub_libass_render_mode_overlay)
}

@Composable
internal fun SubtitleSettingsDialogs(
    dialog: PlaybackDialog?,
    settings: PlayerSettings,
    onUpdate: PlaybackSettingsUpdate,
    onDismiss: () -> Unit
) {
    val style = settings.subtitleStyle
    when (dialog) {
        PlaybackDialog.SUBTITLE_LANGUAGE -> LanguageSelectionDialog(
            title = stringResource(R.string.sub_preferred_lang),
            selectedLanguage = when {
                style.preferredLanguage == "none" -> null
                style.isPreferredLanguageSystemDefault -> SubtitleLanguageOption.DEVICE
                else -> style.preferredLanguage
            },
            showNoneOption = true,
            extraOptions = listOf(SubtitleLanguageOption.DEVICE to stringResource(R.string.appearance_language_system)),
            onLanguageSelected = { language ->
                onUpdate { setSubtitlePreferredLanguage(language ?: "none") }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.SECONDARY_SUBTITLE_LANGUAGE -> LanguageSelectionDialog(
            title = stringResource(R.string.sub_secondary_lang),
            selectedLanguage = style.secondaryPreferredLanguage,
            showNoneOption = true,
            onLanguageSelected = { language ->
                onUpdate { setSubtitleSecondaryLanguage(language) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.TERTIARY_SUBTITLE_LANGUAGE -> LanguageSelectionDialog(
            title = stringResource(R.string.sub_tertiary_lang),
            selectedLanguage = style.tertiaryPreferredLanguage,
            showNoneOption = true,
            onLanguageSelected = { language ->
                onUpdate { setSubtitleTertiaryLanguage(language) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.SUBTITLE_TEXT_COLOR -> ColorSelectionDialog(
            title = stringResource(R.string.sub_text_color),
            colors = subtitleColors,
            selectedColor = Color(style.textColor),
            onColorSelected = { color ->
                onUpdate { setSubtitleTextColor(color.toArgb()) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.SUBTITLE_BACKGROUND_COLOR -> ColorSelectionDialog(
            title = stringResource(R.string.sub_bg_color),
            colors = subtitleBackgroundColors,
            selectedColor = Color(style.backgroundColor),
            showTransparentOption = true,
            onColorSelected = { color ->
                onUpdate { setSubtitleBackgroundColor(color.toArgb()) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.SUBTITLE_OUTLINE_COLOR -> ColorSelectionDialog(
            title = stringResource(R.string.sub_outline_color),
            colors = subtitleOutlineColors,
            selectedColor = Color(style.outlineColor),
            onColorSelected = { color ->
                onUpdate { setSubtitleOutlineColor(color.toArgb()) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.SUBTITLE_HDR_TEXT_COLOR -> ColorSelectionDialog(
            title = stringResource(R.string.sub_hdr_text_color),
            colors = subtitleColors,
            selectedColor = Color(style.hdrTextColor),
            onColorSelected = { color ->
                onUpdate { setSubtitleHdrTextColor(color.toArgb()) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.LIBASS_RENDER_SCALE -> SettingsSingleChoiceDialog(
            title = stringResource(R.string.sub_libass_render_scale),
            options = LibassRenderScale.entries.map { scale ->
                SettingsPickerOption(
                    scale,
                    scale.label,
                    null
                )
            },
            selectedValue = settings.libassRenderScale,
            onOptionSelected = { scale ->
                onUpdate { setLibassRenderScale(scale) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.LIBASS_RENDER_MODE -> SettingsSingleChoiceDialog(
            title = stringResource(R.string.sub_libass_render_mode),
            options = listOf(
                SettingsPickerOption(
                    LibassRenderMode.OVERLAY,
                    stringResource(R.string.sub_libass_render_mode_overlay),
                    stringResource(R.string.sub_libass_render_mode_overlay_sub)
                ),
                SettingsPickerOption(
                    LibassRenderMode.VIDEO_EFFECT,
                    stringResource(R.string.sub_libass_render_mode_video_effect),
                    stringResource(R.string.sub_libass_render_mode_video_effect_sub)
                )
            ),
            selectedValue = settings.libassRenderMode,
            onOptionSelected = { mode ->
                onUpdate { setLibassRenderMode(mode) }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.SOUND_WORDS -> SettingsSingleChoiceDialog(
            title = stringResource(R.string.settings_sound_words),
            subtitle = stringResource(R.string.settings_sound_words_sub),
            options = SoundWords.entries.map { SettingsPickerOption(it, stringResource(soundWordsLabel(it))) },
            selectedValue = soundWords(style),
            onOptionSelected = { chosen ->
                onUpdate {
                    setPreferSdhSubtitles(chosen == SoundWords.PREFER)
                    setSubtitleStripSdh(chosen == SoundWords.REMOVE)
                }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        PlaybackDialog.ADDON_SUBTITLES -> SettingsSingleChoiceDialog(
            title = stringResource(R.string.sub_addon_subtitles),
            subtitle = stringResource(R.string.sub_addon_subtitles_desc),
            options = AddonSubtitles.entries.map { SettingsPickerOption(it, stringResource(addonSubtitlesLabel(it))) },
            selectedValue = addonSubtitles(settings),
            onOptionSelected = { chosen ->
                onUpdate {
                    setAddonSubtitlesEnabled(chosen != AddonSubtitles.OFF)
                    if (chosen != AddonSubtitles.OFF) setPreferAddonSubtitles(chosen == AddonSubtitles.FIRST)
                }
                onDismiss()
            },
            onDismiss = onDismiss
        )
        else -> Unit
    }
}
