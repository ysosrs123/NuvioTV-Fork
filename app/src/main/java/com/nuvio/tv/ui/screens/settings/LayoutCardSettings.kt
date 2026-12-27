@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import com.nuvio.tv.ui.v2.components.arcInset
import com.nuvio.tv.ui.theme.NuvioTheme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import com.nuvio.tv.ui.light.Button
import com.nuvio.tv.ui.light.ButtonDefaults
import com.nuvio.tv.ui.light.Card
import com.nuvio.tv.ui.light.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.build.AppFeaturePolicy
import com.nuvio.tv.core.poster.CustomPosterScreen
import com.nuvio.tv.domain.model.CardDepthStyle
import com.nuvio.tv.domain.model.CardDepthSurface
import com.nuvio.tv.domain.model.ContinueWatchingCardStyle
import com.nuvio.tv.domain.model.ContinueWatchingClickAction
import com.nuvio.tv.domain.model.ContinueWatchingSortMode
import com.nuvio.tv.domain.model.DEFAULT_CARD_DEPTH_EDGE_COVERAGE
import com.nuvio.tv.domain.model.DEFAULT_CARD_DEPTH_EDGE_STRENGTH
import com.nuvio.tv.domain.model.DEFAULT_CARD_DEPTH_SHEEN_STRENGTH
import com.nuvio.tv.domain.model.FocusedPosterTrailerPlaybackTarget
import com.nuvio.tv.domain.model.HomeLayout
import com.nuvio.tv.domain.model.LandscapePosterScope
import com.nuvio.tv.ui.components.CardCwStylePreview
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.PosterCwStylePreview
import com.nuvio.tv.ui.components.WideCwStylePreview
import com.nuvio.tv.ui.components.cardDepthVisual
import kotlinx.coroutines.launch

@Composable
internal fun LayoutContinueWatchingSection(
    uiState: LayoutSettingsUiState,
    onEvent: (LayoutSettingsEvent) -> Unit
) {
    var showSortModeDialog by rememberSaveable { mutableStateOf(false) }
    var showClickActionDialog by rememberSaveable { mutableStateOf(false) }
    SettingsToggleRow(
        title = stringResource(R.string.layout_cw_enabled),
        subtitle = stringResource(R.string.layout_cw_enabled_sub),
        checked = uiState.continueWatchingEnabled,
        onToggle = { onEvent(LayoutSettingsEvent.SetContinueWatchingEnabled(!uiState.continueWatchingEnabled)) }
    )
    if (uiState.continueWatchingEnabled) {
        val firstStyleFocusRequester = remember { FocusRequester() }
        val episodeThumbnailsApply = uiState.continueWatchingCardStyle != ContinueWatchingCardStyle.POSTER
        val sortSubtitle = stringResource(R.string.layout_cw_sort_mode_sub)
        val comingUpNote = stringResource(R.string.calendar_coming_up_takes_upcoming)
        val showComingUpNote = uiState.continueWatchingSortMode == ContinueWatchingSortMode.SPLIT_UPCOMING &&
            calendarComingUpRowOn()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .settingsOptionRow(firstStyleFocusRequester),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            listOf(
                ContinueWatchingCardStyle.CARD,
                ContinueWatchingCardStyle.WIDE,
                ContinueWatchingCardStyle.POSTER
            ).forEachIndexed { index, style ->
                CwStyleCard(
                    style = style,
                    isSelected = uiState.continueWatchingCardStyle == style,
                    onClick = { onEvent(LayoutSettingsEvent.SetContinueWatchingCardStyle(style)) },
                    modifier = Modifier
                        .weight(1f)
                        .then(if (index == 0) Modifier.focusRequester(firstStyleFocusRequester) else Modifier)
                )
            }
        }
        SettingsActionRow(
            title = stringResource(R.string.layout_cw_click_action),
            subtitle = stringResource(R.string.layout_cw_click_action_sub),
            value = cwClickActionLabel(uiState.continueWatchingClickAction),
            onClick = { showClickActionDialog = true }
        )
        if (episodeThumbnailsApply && uiState.useEpisodeThumbnailsInCw) {
            SettingsToggleRow(
                title = stringResource(R.string.layout_blur_cw_next_up),
                subtitle = stringResource(R.string.layout_blur_cw_next_up_sub),
                checked = uiState.blurContinueWatchingNextUp,
                onToggle = { onEvent(LayoutSettingsEvent.SetBlurContinueWatchingNextUp(!uiState.blurContinueWatchingNextUp)) }
            )
        }
        SettingsFoldRow(SettingsFold.MORE_CONTINUE, changed = continueExtrasChanged(uiState)) {
            if (episodeThumbnailsApply) {
                SettingsToggleRow(
                    title = stringResource(R.string.layout_use_episode_thumbnails_cw),
                    subtitle = stringResource(R.string.layout_use_episode_thumbnails_cw_sub),
                    checked = uiState.useEpisodeThumbnailsInCw,
                    onToggle = { onEvent(LayoutSettingsEvent.SetUseEpisodeThumbnailsInCw(!uiState.useEpisodeThumbnailsInCw)) }
                )
            }
            SettingsToggleRow(
                title = stringResource(R.string.layout_cw_episodes_left),
                subtitle = stringResource(R.string.layout_cw_episodes_left_sub),
                checked = uiState.cwEpisodesLeftEnabled,
                onToggle = { onEvent(LayoutSettingsEvent.SetCwEpisodesLeftEnabled(!uiState.cwEpisodesLeftEnabled)) }
            )
            SettingsToggleRow(
                title = stringResource(R.string.layout_next_up_furthest_episode),
                subtitle = stringResource(R.string.layout_next_up_furthest_episode_sub),
                checked = uiState.nextUpFromFurthestEpisode,
                onToggle = { onEvent(LayoutSettingsEvent.SetNextUpFromFurthestEpisode(!uiState.nextUpFromFurthestEpisode)) }
            )
            SettingsToggleRow(
                title = stringResource(R.string.layout_show_unaired_next_up),
                subtitle = stringResource(R.string.layout_show_unaired_next_up_sub),
                checked = uiState.showUnairedNextUp,
                onToggle = { onEvent(LayoutSettingsEvent.SetShowUnairedNextUp(!uiState.showUnairedNextUp)) }
            )
            SettingsActionRow(
                title = stringResource(R.string.layout_cw_sort_mode),
                subtitle = sortSubtitle,
                subtitleContent = if (showComingUpNote) {
                    { focused, alpha ->
                        Text(
                            text = sortSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = settingsRowText(NuvioTheme.colors.TextSecondary.copy(alpha = alpha), focused, secondary = true),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(NuvioTheme.spacing.xxs))
                        Text(
                            text = comingUpNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = settingsStatusText(NuvioTheme.colors.Secondary.copy(alpha = alpha), focused),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    null
                },
                value = when (uiState.continueWatchingSortMode) {
                    ContinueWatchingSortMode.DEFAULT -> stringResource(R.string.layout_cw_sort_default)
                    ContinueWatchingSortMode.STREAMING_STYLE -> stringResource(R.string.layout_cw_sort_streaming)
                    ContinueWatchingSortMode.SPLIT_UPCOMING -> stringResource(R.string.layout_cw_sort_split_upcoming)
                },
                onClick = { showSortModeDialog = true }
            )
        }
    }
    uiState.tvHomeRowShown?.let { shown ->
        SettingsToggleRow(
            title = stringResource(R.string.layout_cw_tv_home),
            subtitle = stringResource(R.string.layout_cw_tv_home_sub),
            checked = shown,
            onToggle = { onEvent(LayoutSettingsEvent.SetTvHomeRow(!shown)) }
        )
    }
    if (showClickActionDialog) {
        ContinueWatchingClickActionDialog(
            currentAction = uiState.continueWatchingClickAction,
            onActionSelected = { action ->
                onEvent(LayoutSettingsEvent.SetContinueWatchingClickAction(action))
                showClickActionDialog = false
            },
            onDismiss = { showClickActionDialog = false }
        )
    }
    if (showSortModeDialog) {
        ContinueWatchingSortModeDialog(
            currentMode = uiState.continueWatchingSortMode,
            onModeSelected = { mode ->
                onEvent(LayoutSettingsEvent.SetContinueWatchingSortMode(mode))
                showSortModeDialog = false
            },
            onDismiss = { showSortModeDialog = false }
        )
    }
}

internal fun LayoutSettingsUiState.focusedPosterHasOptions(): Boolean {
    val modernLandscape = selectedLayout == HomeLayout.MODERN && modernLandscapePostersEnabled
    return selectedLayout != HomeLayout.GRID && (!modernLandscape || AppFeaturePolicy.inAppTrailerPlaybackEnabled)
}

/** On Modern Home the card itself plays the trailer only when that is the chosen trailer location. */
internal fun LayoutSettingsUiState.showsTrailerLogoRow(): Boolean =
    selectedLayout != HomeLayout.MODERN ||
        focusedPosterBackdropTrailerPlaybackTarget == FocusedPosterTrailerPlaybackTarget.EXPANDED_CARD

@Composable
internal fun LayoutFocusedPosterSection(
    uiState: LayoutSettingsUiState,
    onEvent: (LayoutSettingsEvent) -> Unit
) {
    val isModern = uiState.selectedLayout == HomeLayout.MODERN
    val isLandscapeActive = uiState.modernLandscapePostersEnabled
    val isModernLandscape = isModern && isLandscapeActive
    val showAutoplayRow = AppFeaturePolicy.inAppTrailerPlaybackEnabled &&
        (isV2Settings() || uiState.focusedPosterBackdropExpandEnabled || isModernLandscape)

    if (!isModernLandscape) {
        SettingsToggleRow(
            title = stringResource(R.string.layout_expand_poster),
            subtitle = stringResource(R.string.layout_expand_poster_sub),
            checked = uiState.focusedPosterBackdropExpandEnabled,
            onToggle = {
                onEvent(LayoutSettingsEvent.SetFocusedPosterBackdropExpandEnabled(!uiState.focusedPosterBackdropExpandEnabled))
            }
        )
        if (uiState.focusedPosterBackdropExpandEnabled) {
            SliderSettingsItem(
                title = stringResource(R.string.layout_expand_delay),
                subtitle = stringResource(R.string.layout_expand_delay_sub),
                value = uiState.focusedPosterBackdropExpandDelaySeconds,
                valueText = "${uiState.focusedPosterBackdropExpandDelaySeconds}s",
                minValue = 0,
                maxValue = 10,
                step = 1,
                onValueChange = { seconds ->
                    onEvent(LayoutSettingsEvent.SetFocusedPosterBackdropExpandDelaySeconds(seconds))
                }
            )
        }
    }

    if (showAutoplayRow) {
        SettingsToggleRow(
            title = stringResource(
                if (isModern) R.string.layout_autoplay_trailer else R.string.layout_autoplay_trailer_expanded
            ),
            subtitle = stringResource(
                when {
                    AppFeaturePolicy.youTubeTrailerPlaybackEnabled ->
                        if (isModern) R.string.layout_autoplay_trailer_sub else R.string.layout_autoplay_trailer_expanded_sub
                    isModern -> R.string.layout_autoplay_trailer_sub_direct_only
                    else -> R.string.layout_autoplay_trailer_expanded_sub_direct_only
                }
            ),
            checked = uiState.focusedPosterBackdropTrailerEnabled,
            onToggle = {
                onEvent(LayoutSettingsEvent.SetFocusedPosterBackdropTrailerEnabled(!uiState.focusedPosterBackdropTrailerEnabled))
            }
        )
        if (uiState.focusedPosterBackdropTrailerEnabled) {
            SettingsToggleRow(
                title = stringResource(R.string.layout_trailer_muted),
                subtitle = stringResource(
                    if (isModern) R.string.layout_trailer_muted_sub_preview else R.string.layout_trailer_muted_sub_expanded
                ),
                checked = uiState.focusedPosterBackdropTrailerMuted,
                onToggle = {
                    onEvent(LayoutSettingsEvent.SetFocusedPosterBackdropTrailerMuted(!uiState.focusedPosterBackdropTrailerMuted))
                }
            )
            if (isModern) {
                ModernTrailerPlaybackTargetRow(
                    selectedTarget = uiState.focusedPosterBackdropTrailerPlaybackTarget,
                    onTargetSelected = { target ->
                        onEvent(LayoutSettingsEvent.SetFocusedPosterBackdropTrailerPlaybackTarget(target))
                    }
                )
            }
            if (uiState.showsTrailerLogoRow()) {
                SettingsToggleRow(
                    title = stringResource(R.string.layout_trailer_logo),
                    subtitle = stringResource(R.string.layout_trailer_logo_sub),
                    checked = uiState.focusedPosterBackdropTrailerLogoEnabled,
                    onToggle = {
                        onEvent(
                            LayoutSettingsEvent.SetFocusedPosterBackdropTrailerLogoEnabled(
                                !uiState.focusedPosterBackdropTrailerLogoEnabled
                            )
                        )
                    }
                )
            }
        }
    }
}

@Composable
internal fun posterWidthOptions() = listOf(
    PresetOption(stringResource(R.string.layout_preset_compact), 104),
    PresetOption(stringResource(R.string.layout_preset_dense), 112),
    PresetOption(stringResource(R.string.layout_preset_standard), 120),
    PresetOption(stringResource(R.string.layout_preset_balanced), 126),
    PresetOption(stringResource(R.string.layout_preset_comfort), 134),
    PresetOption(stringResource(R.string.layout_preset_large), 140),
    PresetOption(stringResource(R.string.layout_preset_extra_large), 176)
)

@Composable
internal fun cwCardStyleLabel(style: ContinueWatchingCardStyle): String = stringResource(
    when (style) {
        ContinueWatchingCardStyle.CARD -> R.string.layout_cw_card_style_card
        ContinueWatchingCardStyle.WIDE -> R.string.layout_cw_card_style_wide
        ContinueWatchingCardStyle.POSTER -> R.string.layout_cw_card_style_poster
    }
)

@Composable
internal fun cwClickActionLabel(action: ContinueWatchingClickAction): String = stringResource(
    when (action) {
        ContinueWatchingClickAction.STREAM -> R.string.layout_cw_click_stream
        ContinueWatchingClickAction.DETAILS -> R.string.layout_cw_click_details
        ContinueWatchingClickAction.DETAILS_FOR_UPCOMING -> R.string.layout_cw_click_details_upcoming
    }
)

@Composable
internal fun LayoutPosterCardSection(
    uiState: LayoutSettingsUiState,
    onEvent: (LayoutSettingsEvent) -> Unit
) {
    val widthOptions = posterWidthOptions()
    val radiusOptions = listOf(
        PresetOption(stringResource(R.string.layout_preset_sharp), 0),
        PresetOption(stringResource(R.string.layout_preset_subtle), 4),
        PresetOption(stringResource(R.string.layout_preset_classic), 8),
        PresetOption(stringResource(R.string.layout_preset_rounded), 12),
        PresetOption(stringResource(R.string.layout_preset_pill), 16)
    )
    OptionRow(
        title = stringResource(R.string.layout_card_width),
        selectedValue = uiState.posterCardWidthDp,
        options = widthOptions,
        onSelected = { width -> onEvent(LayoutSettingsEvent.SetPosterCardWidth(width)) }
    )
    OptionRow(
        title = stringResource(R.string.layout_card_radius),
        selectedValue = uiState.posterCardCornerRadiusDp,
        options = radiusOptions,
        onSelected = { radius -> onEvent(LayoutSettingsEvent.SetPosterCardCornerRadius(radius)) }
    )
    LandscapePosterScopeRow(
        selectedScope = uiState.landscapePosterScope,
        onScopeSelected = { scope -> onEvent(LayoutSettingsEvent.SetLandscapePosterScope(scope)) }
    )
    SettingsFoldRow(SettingsFold.MORE_POSTERS, changed = posterExtrasChanged(uiState)) {
        SettingsToggleRow(
            title = stringResource(R.string.layout_always_show_landscape_clearlogo),
            subtitle = stringResource(R.string.layout_always_show_landscape_clearlogo_sub),
            checked = uiState.alwaysShowLandscapeClearlogo,
            onToggle = { onEvent(LayoutSettingsEvent.SetAlwaysShowLandscapeClearlogo(!uiState.alwaysShowLandscapeClearlogo)) }
        )
        SettingsToggleRow(
            title = stringResource(R.string.layout_addon_landscape_backdrop_logo),
            subtitle = stringResource(R.string.layout_addon_landscape_backdrop_logo_sub),
            checked = uiState.addonLandscapeBackdropLogo,
            onToggle = { onEvent(LayoutSettingsEvent.SetAddonLandscapeBackdropLogo(!uiState.addonLandscapeBackdropLogo)) }
        )
        SettingsToggleRow(
            title = stringResource(R.string.layout_show_library_badge),
            subtitle = stringResource(R.string.layout_show_library_badge_sub),
            checked = uiState.showLibraryBadge,
            onToggle = { onEvent(LayoutSettingsEvent.SetShowLibraryBadge(!uiState.showLibraryBadge)) }
        )
        SettingsResetButton(
            text = stringResource(R.string.layout_reset_default),
            onClick = { onEvent(LayoutSettingsEvent.ResetPosterCardStyle) }
        )
    }
}

@Composable
internal fun LayoutCardDepthSection(
    uiState: LayoutSettingsUiState,
    onEvent: (LayoutSettingsEvent) -> Unit
) {
    var showFineTuneDialog by rememberSaveable { mutableStateOf(false) }

    CardDepthStyleControls(
        style = uiState.cardDepthStyle,
        onEnabledChange = { enabled -> onEvent(LayoutSettingsEvent.SetCardDepthEnabled(enabled)) },
        onEdgeStrengthChange = { strength -> onEvent(LayoutSettingsEvent.SetCardDepthEdgeStrength(strength)) },
        onSheenStrengthChange = { strength -> onEvent(LayoutSettingsEvent.SetCardDepthSheenStrength(strength)) },
        onEdgeCoverageChange = { coverage -> onEvent(LayoutSettingsEvent.SetCardDepthEdgeCoverage(coverage)) },
        onSurfaceEnabledChange = { surface, enabled ->
            onEvent(LayoutSettingsEvent.SetCardDepthSurfaceEnabled(surface, enabled))
        },
        onFineTune = { showFineTuneDialog = true },
        onReset = { onEvent(LayoutSettingsEvent.ResetCardDepthStyle) }
    )

    if (showFineTuneDialog) {
        CardDepthFineTuneDialog(
            style = uiState.cardDepthStyle,
            onEdgeStrengthChange = { strength -> onEvent(LayoutSettingsEvent.SetCardDepthEdgeStrength(strength)) },
            onSheenStrengthChange = { strength -> onEvent(LayoutSettingsEvent.SetCardDepthSheenStrength(strength)) },
            onEdgeCoverageChange = { coverage -> onEvent(LayoutSettingsEvent.SetCardDepthEdgeCoverage(coverage)) },
            onReset = {
                onEvent(LayoutSettingsEvent.SetCardDepthEdgeStrength(DEFAULT_CARD_DEPTH_EDGE_STRENGTH))
                onEvent(LayoutSettingsEvent.SetCardDepthSheenStrength(DEFAULT_CARD_DEPTH_SHEEN_STRENGTH))
                onEvent(LayoutSettingsEvent.SetCardDepthEdgeCoverage(DEFAULT_CARD_DEPTH_EDGE_COVERAGE))
            },
            onDismiss = { showFineTuneDialog = false }
        )
    }
}

@Composable
internal fun LayoutCustomPosterSection(
    uiState: LayoutSettingsUiState,
    onEvent: (LayoutSettingsEvent) -> Unit,
    onConfigureViaPhone: () -> Unit,
    focusRequester: FocusRequester
) {
    val pattern = uiState.customPosterUrlPattern
    val isActive = pattern.isNotBlank()

    SettingsNote(text = stringResource(R.string.layout_custom_poster_description))
    if (isActive) {
        Text(
            text = pattern,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = NuvioTheme.colors.TextSecondary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .arcInset(RoundedCornerShape(10.dp), NuvioTheme.colors.BackgroundElevated)
                .padding(horizontal = 14.dp, vertical = NuvioTheme.spacing.md)
        )
    }
    SettingsActionRow(
        title = stringResource(R.string.layout_custom_poster_qr),
        subtitle = if (isActive) stringResource(R.string.layout_custom_poster_active) else null,
        onClick = onConfigureViaPhone,
        modifier = Modifier.focusRequester(focusRequester)
    )
    if (isActive) {
        SettingsActionRow(
            title = stringResource(R.string.layout_custom_poster_clear),
            subtitle = null,
            onClick = { onEvent(LayoutSettingsEvent.ClearCustomPosterSettings) }
        )
        SettingsSectionLabel(text = stringResource(R.string.settings_card_depth_apply_to))
        listOf(
            CustomPosterScreen.HOME to R.string.layout_custom_poster_screen_home,
            CustomPosterScreen.CONTINUE_WATCHING to R.string.layout_custom_poster_screen_continue_watching,
            CustomPosterScreen.COLLECTIONS to R.string.layout_custom_poster_screen_collections,
            CustomPosterScreen.LIBRARY to R.string.layout_custom_poster_screen_library,
            CustomPosterScreen.SEARCH to R.string.layout_custom_poster_screen_search,
            CustomPosterScreen.DETAILS to R.string.layout_custom_poster_screen_details,
            CustomPosterScreen.TV_RECOMMENDATIONS to R.string.layout_custom_poster_screen_tv_recommendations
        ).forEach { (screen, label) ->
            val enabled = screen in uiState.customPosterEnabledScreens
            SettingsToggleRow(
                title = stringResource(label),
                subtitle = null,
                checked = enabled,
                onToggle = { onEvent(LayoutSettingsEvent.SetCustomPosterScreenEnabled(screen, !enabled)) }
            )
        }
    }
}

@Composable
private fun CwStyleCard(
    style: ContinueWatchingCardStyle,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }

    Card(
        onClick = onClick,
        modifier = modifier
            .onFocusChanged { state ->
                val nowFocused = state.isFocused
                if (isFocused != nowFocused) {
                    isFocused = nowFocused
                }
            }
            .semantics {
                role = Role.RadioButton
                this.selected = isSelected
            },
        colors = CardDefaults.colors(
            containerColor = NuvioTheme.colors.Background,
            focusedContainerColor = NuvioTheme.colors.Background
        ),
        border = CardDefaults.border(
            border = if (isSelected) Border(
                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.hairline),
                shape = RoundedCornerShape(SettingsSecondaryCardRadius)
            ) else Border.None,
            focusedBorder = Border(
                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                shape = RoundedCornerShape(SettingsSecondaryCardRadius)
            )
        ),
        shape = CardDefaults.shape(RoundedCornerShape(SettingsSecondaryCardRadius)),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp)
            ) {
                when (style) {
                    ContinueWatchingCardStyle.CARD -> CardCwStylePreview(modifier = Modifier.fillMaxSize())
                    ContinueWatchingCardStyle.WIDE -> WideCwStylePreview(modifier = Modifier.fillMaxSize())
                    ContinueWatchingCardStyle.POSTER -> PosterCwStylePreview(modifier = Modifier.fillMaxSize())
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = NuvioTheme.colors.FocusRing,
                        modifier = Modifier
                            .size(NuvioTheme.spacing.lg)
                            .padding(end = 6.dp)
                    )
                }
                Text(
                    text = cwCardStyleLabel(style),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isSelected || isFocused) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary
                )
            }
        }
    }
}

@Composable
private fun ContinueWatchingClickActionDialog(
    currentAction: ContinueWatchingClickAction,
    onActionSelected: (ContinueWatchingClickAction) -> Unit,
    onDismiss: () -> Unit
) {
    val options = listOf(
        SettingsPickerOption(
            ContinueWatchingClickAction.STREAM,
            stringResource(R.string.layout_cw_click_stream),
            stringResource(R.string.layout_cw_click_stream_desc)
        ),
        SettingsPickerOption(
            ContinueWatchingClickAction.DETAILS,
            stringResource(R.string.layout_cw_click_details),
            stringResource(R.string.layout_cw_click_details_desc)
        ),
        SettingsPickerOption(
            ContinueWatchingClickAction.DETAILS_FOR_UPCOMING,
            stringResource(R.string.layout_cw_click_details_upcoming),
            stringResource(R.string.layout_cw_click_details_upcoming_desc)
        )
    )

    SettingsSingleChoiceDialog(
        title = stringResource(R.string.layout_cw_click_action),
        options = options,
        selectedValue = currentAction,
        onOptionSelected = onActionSelected,
        onDismiss = onDismiss,
        width = 420.dp,
        maxHeight = 320.dp
    )
}

@Composable
private fun ContinueWatchingSortModeDialog(
    currentMode: ContinueWatchingSortMode,
    onModeSelected: (ContinueWatchingSortMode) -> Unit,
    onDismiss: () -> Unit
) {
    val options = listOf(
        SettingsPickerOption(
            ContinueWatchingSortMode.DEFAULT,
            stringResource(R.string.layout_cw_sort_default),
            stringResource(R.string.layout_cw_sort_default_desc)
        ),
        SettingsPickerOption(
            ContinueWatchingSortMode.STREAMING_STYLE,
            stringResource(R.string.layout_cw_sort_streaming),
            stringResource(R.string.layout_cw_sort_streaming_desc)
        ),
        SettingsPickerOption(
            ContinueWatchingSortMode.SPLIT_UPCOMING,
            stringResource(R.string.layout_cw_sort_split_upcoming),
            stringResource(R.string.layout_cw_sort_split_upcoming_desc),
            note = stringResource(R.string.calendar_coming_up_takes_upcoming)
        )
    )

    SettingsSingleChoiceDialog(
        title = stringResource(R.string.layout_cw_sort_mode),
        options = options,
        selectedValue = currentMode,
        onOptionSelected = onModeSelected,
        onDismiss = onDismiss,
        width = 420.dp,
        maxHeight = 320.dp
    )
}

@Composable
private fun LandscapePosterScopeRow(
    selectedScope: LandscapePosterScope,
    onScopeSelected: (LandscapePosterScope) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    val rowFocus = remember { FocusRequester() }
    val rowVisibility = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    val options = listOf(
        SettingsPickerOption(
            LandscapePosterScope.OFF,
            stringResource(R.string.layout_landscape_posters_off),
            stringResource(R.string.layout_landscape_posters_off_desc)
        ),
        SettingsPickerOption(
            LandscapePosterScope.HOME_ONLY,
            stringResource(R.string.layout_landscape_posters_home_only),
            stringResource(R.string.layout_landscape_posters_home_only_desc)
        ),
        SettingsPickerOption(
            LandscapePosterScope.EVERYWHERE,
            stringResource(R.string.layout_landscape_posters_everywhere),
            stringResource(R.string.layout_landscape_posters_everywhere_desc)
        )
    )
    val dismiss: () -> Unit = {
        open = false
        scope.launch {
            repeat(2) { withFrameNanos { } }
            rowFocus.requestFocus()
            rowVisibility.bringIntoView()
        }
    }
    SettingsActionRow(
        title = stringResource(R.string.layout_landscape_posters),
        subtitle = stringResource(R.string.layout_landscape_posters_sub),
        value = options.first { it.value == selectedScope }.title,
        modifier = Modifier.focusRequester(rowFocus).bringIntoViewRequester(rowVisibility),
        onClick = { open = true }
    )
    if (open) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.layout_landscape_posters),
            options = options,
            selectedValue = selectedScope,
            onOptionSelected = { onScopeSelected(it); dismiss() },
            onDismiss = dismiss,
            width = 480.dp
        )
    }
}

@Composable
private fun ModernTrailerPlaybackTargetRow(
    selectedTarget: FocusedPosterTrailerPlaybackTarget,
    onTargetSelected: (FocusedPosterTrailerPlaybackTarget) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    val rowFocus = remember { FocusRequester() }
    val rowVisibility = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    val options = listOf(
        SettingsPickerOption(FocusedPosterTrailerPlaybackTarget.EXPANDED_CARD, stringResource(R.string.layout_trailer_expanded_card)),
        SettingsPickerOption(FocusedPosterTrailerPlaybackTarget.HERO_MEDIA, stringResource(R.string.layout_trailer_hero_media)),
        SettingsPickerOption(FocusedPosterTrailerPlaybackTarget.FEATHERED_WINDOW, stringResource(R.string.layout_trailer_feathered))
    )
    val dismiss: () -> Unit = {
        open = false
        scope.launch {
            repeat(2) { withFrameNanos { } }
            rowFocus.requestFocus()
            rowVisibility.bringIntoView()
        }
    }
    SettingsActionRow(
        title = stringResource(R.string.layout_trailer_location),
        subtitle = stringResource(R.string.layout_trailer_location_sub),
        value = options.first { it.value == selectedTarget }.title,
        modifier = Modifier.focusRequester(rowFocus).bringIntoViewRequester(rowVisibility),
        onClick = { open = true }
    )
    if (open) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.layout_trailer_location),
            options = options,
            selectedValue = selectedTarget,
            onOptionSelected = { onTargetSelected(it); dismiss() },
            onDismiss = dismiss
        )
    }
}

@Composable
private fun CardDepthStyleControls(
    style: CardDepthStyle,
    onEnabledChange: (Boolean) -> Unit,
    onEdgeStrengthChange: (Int) -> Unit,
    onSheenStrengthChange: (Int) -> Unit,
    onEdgeCoverageChange: (Int) -> Unit,
    onSurfaceEnabledChange: (CardDepthSurface, Boolean) -> Unit,
    onFineTune: () -> Unit,
    onReset: () -> Unit
) {
    val edgeOptions = listOf(
        PresetOption(stringResource(R.string.settings_card_depth_edge_subtle), 28),
        PresetOption(stringResource(R.string.settings_card_depth_edge_balanced), 42),
        PresetOption(stringResource(R.string.settings_card_depth_edge_bold), 56)
    )
    val sheenOptions = listOf(
        PresetOption(stringResource(R.string.settings_card_depth_sheen_off), 0),
        PresetOption(stringResource(R.string.settings_card_depth_sheen_soft), 10),
        PresetOption(stringResource(R.string.settings_card_depth_sheen_bright), 16)
    )
    val coverageOptions = listOf(
        PresetOption(stringResource(R.string.settings_card_depth_coverage_top), 0),
        PresetOption(stringResource(R.string.settings_card_depth_coverage_half), 50),
        PresetOption(stringResource(R.string.settings_card_depth_coverage_full), 100)
    )
    val surfaces = listOf(
        stringResource(R.string.settings_card_depth_surface_posters) to CardDepthSurface.POSTERS,
        stringResource(R.string.settings_card_depth_surface_continue_watching) to CardDepthSurface.CONTINUE_WATCHING,
        stringResource(R.string.settings_card_depth_surface_episodes) to CardDepthSurface.EPISODE_CARDS,
        stringResource(R.string.settings_card_depth_surface_cast) to CardDepthSurface.CAST,
        stringResource(R.string.settings_card_depth_surface_trailers) to CardDepthSurface.TRAILERS
    )

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
    ) {
        SettingsToggleRow(
            title = stringResource(R.string.settings_card_depth_enabled),
            subtitle = stringResource(R.string.settings_card_depth_description),
            checked = style.enabled,
            onToggle = { onEnabledChange(!style.enabled) }
        )

        if (style.enabled) {
            OptionRow(
                title = stringResource(R.string.settings_card_depth_edge),
                selectedValue = style.edgeStrength,
                options = edgeOptions,
                onSelected = onEdgeStrengthChange
            )
            OptionRow(
                title = stringResource(R.string.settings_card_depth_sheen),
                selectedValue = style.sheenStrength,
                options = sheenOptions,
                onSelected = onSheenStrengthChange
            )
            OptionRow(
                title = stringResource(R.string.settings_card_depth_edge_coverage),
                selectedValue = style.edgeCoverage,
                options = coverageOptions,
                onSelected = onEdgeCoverageChange
            )
            SettingsActionRow(
                title = stringResource(R.string.settings_card_depth_fine_tune),
                subtitle = stringResource(R.string.settings_card_depth_fine_tune_hint_tv),
                onClick = onFineTune,
                trailingIcon = Icons.Default.Tune
            )
            SettingsSectionLabel(text = stringResource(R.string.settings_card_depth_apply_to))
            surfaces.forEach { (title, surface) ->
                SettingsToggleRow(
                    title = title,
                    subtitle = null,
                    checked = style.isSurfaceEnabled(surface),
                    onToggle = {
                        onSurfaceEnabledChange(surface, !style.isSurfaceEnabled(surface))
                    }
                )
            }
        }

        SettingsResetButton(
            text = stringResource(R.string.layout_reset_default),
            onClick = onReset
        )
    }
}

@Composable
private fun CardDepthFineTuneDialog(
    style: CardDepthStyle,
    onEdgeStrengthChange: (Int) -> Unit,
    onSheenStrengthChange: (Int) -> Unit,
    onEdgeCoverageChange: (Int) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val initialFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        initialFocusRequester.requestFocus()
    }

    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.settings_card_depth_fine_tune_title),
        subtitle = stringResource(R.string.settings_card_depth_fine_tune_hint_tv),
        width = 680.dp,
        usePlatformDefaultWidth = false
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            CardDepthPreview(
                style = style,
                modifier = Modifier
                    .width(260.dp)
                    .aspectRatio(2f / 3f)
            )
            Column(
                modifier = Modifier
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
            ) {
                SliderSettingsItem(
                    title = stringResource(R.string.settings_card_depth_edge_value),
                    value = style.edgeStrength.coerceAtMost(70),
                    valueText = "${style.edgeStrength}%",
                    minValue = 0,
                    maxValue = 70,
                    step = 1,
                    onValueChange = onEdgeStrengthChange,
                    modifier = Modifier.focusRequester(initialFocusRequester)
                )
                SliderSettingsItem(
                    title = stringResource(R.string.settings_card_depth_sheen_value),
                    value = style.sheenStrength.coerceAtMost(25),
                    valueText = "${style.sheenStrength}%",
                    minValue = 0,
                    maxValue = 25,
                    step = 1,
                    onValueChange = onSheenStrengthChange
                )
                SliderSettingsItem(
                    title = stringResource(R.string.settings_card_depth_coverage_value),
                    value = style.edgeCoverage,
                    valueText = "${style.edgeCoverage}%",
                    minValue = 0,
                    maxValue = 100,
                    step = 1,
                    onValueChange = onEdgeCoverageChange
                )
                CardDepthResetButton(
                    onClick = onReset,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun CardDepthResetButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(SettingsSecondaryCardRadius)
    Button(
        onClick = onClick,
        modifier = modifier,
        shape = ButtonDefaults.shape(shape = shape),
        colors = ButtonDefaults.colors(
            containerColor = NuvioTheme.colors.Background,
            focusedContainerColor = NuvioTheme.colors.Background
        ),
        border = ButtonDefaults.border(
            border = Border(
                border = BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border),
                shape = shape
            ),
            focusedBorder = Border(
                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                shape = shape
            )
        )
    ) {
        Text(
            text = stringResource(R.string.layout_reset_default),
            style = MaterialTheme.typography.titleMedium,
            color = NuvioTheme.colors.TextPrimary
        )
    }
}

@Composable
private fun CardDepthPreview(
    style: CardDepthStyle,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(NuvioTheme.radii.lg)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF33415C),
                        Color(0xFF232D42),
                        Color(0xFF141A28)
                    )
                )
            )
            .cardDepthVisual(
                shape = shape,
                edgeStrength = style.edgeStrength.toFloat(),
                sheenStrength = style.sheenStrength.toFloat(),
                edgeCoverage = style.edgeCoverage.toFloat()
            )
    )
}

@Composable
private fun OptionRow(
    title: String,
    selectedValue: Int,
    options: List<PresetOption>,
    onSelected: (Int) -> Unit
) {
    val selectedLabel = options.firstOrNull { it.value == selectedValue }?.label ?: stringResource(R.string.layout_custom)

    Text(
        text = "$title ($selectedLabel)",
        style = MaterialTheme.typography.labelLarge,
        color = NuvioTheme.colors.TextSecondary
    )

    val firstOptionFocusRequester = remember { FocusRequester() }
    LazyRow(
        modifier = Modifier.settingsOptionRow(firstOptionFocusRequester),
        contentPadding = PaddingValues(end = NuvioTheme.spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
    ) {
        itemsIndexed(
            items = options,
            key = { _, option -> option.value }
        ) { optionIndex, option ->
            ValueChip(
                label = option.label,
                isSelected = option.value == selectedValue,
                onClick = { onSelected(option.value) },
                modifier = if (optionIndex == 0) {
                    Modifier.focusRequester(firstOptionFocusRequester)
                } else {
                    Modifier
                }
            )
        }
    }
}

@Composable
private fun ValueChip(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    SettingsChoiceChip(
        modifier = modifier,
        label = label,
        selected = isSelected,
        onClick = onClick
    )
}

internal data class PresetOption(
    val label: String,
    val value: Int
)
