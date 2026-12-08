@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.ui.draw.drawWithCache
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.screens.ambient.AMBIENT_BEFORE_OLED_DIM
import com.nuvio.tv.ui.theme.NuvioTheme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Process
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import android.widget.Toast
import kotlinx.coroutines.launch
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.LocaleCache
import com.nuvio.tv.R
import com.nuvio.tv.ui.support.SupportNuvioDialog
import com.nuvio.tv.domain.model.AppIconChoice
import com.nuvio.tv.domain.model.AppTheme
import com.nuvio.tv.domain.model.CustomThemeColors
import com.nuvio.tv.domain.model.SettingsUiStyle
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.ThemeColors
import com.nuvio.tv.ui.theme.accentBrush
import com.nuvio.tv.ui.theme.getFontFamily
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun ThemeSettingsScreen(
    viewModel: ThemeSettingsViewModel = hiltViewModel(),
    onBackPress: () -> Unit
) {
    BackHandler { onBackPress() }

    SettingsStandaloneScaffold(
        title = stringResource(R.string.appearance_title),
        subtitle = stringResource(R.string.appearance_subtitle)
    ) {
        ThemeSettingsContent(viewModel = viewModel)
    }
}

// The Nuvio V2 page's lazy items in the order they are listed below. Keep it in step with the list:
// Back from Atmosphere's own page scrolls to the index taken from here.
internal val AppearanceV2ItemOrder = listOf(
    "header", "v2_experience", "v2_quality", "v2_scale", "color_theme", "atmosphere",
    "screensaver", "launcher_artwork", "font_language"
)
internal val APPEARANCE_ATMOSPHERE_ITEM = AppearanceV2ItemOrder.indexOf("atmosphere")

// The chip that takes focus when the colour row is entered with nothing to restore. The row is lazy, so only
// a chip that is laid out can take it; locked chips follow the themes and never do.
internal fun themeRowEntryIndex(selectedIndex: Int, laidOut: Collection<Int>, themeCount: Int): Int? = when {
    selectedIndex in 0 until themeCount && selectedIndex in laidOut -> selectedIndex
    themeCount > 0 && 0 in laidOut -> 0
    else -> laidOut.filter { it in 0 until themeCount }.minOrNull()
}

// Entering the page from the menu lands on its first row in both interfaces; only the return from
// Atmosphere's own page goes back to that card.
internal fun experienceRowTakesEntryFocus(isV2: Boolean, returnToAtmosphere: Boolean): Boolean =
    !(isV2 && returnToAtmosphere)

@Composable
fun ThemeSettingsContent(
    viewModel: ThemeSettingsViewModel = hiltViewModel(),
    initialFocusRequester: FocusRequester? = null,
    onNavigateToSignIn: (() -> Unit)? = null,
    onOpenAtmosphere: () -> Unit = {},
    returnToAtmosphere: Boolean = false
) {
    val isV2 = com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val appIconState by viewModel.appIconState.collectAsStateWithLifecycle()
    var showFontDialog by remember { mutableStateOf(false) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var showAppIconDialog by remember { mutableStateOf(false) }
    var showCustomThemeDialog by remember(uiState.customThemeGradientEnabled) { mutableStateOf(false) }
    var restoreCustomThemeFocus by remember { mutableStateOf(false) }
    var appIconConfirmation by remember { mutableStateOf<AppIconChoice?>(null) }
    var appIconLastPicked by remember { mutableStateOf<AppIconChoice?>(null) }
    var showSupportDialog by remember { mutableStateOf(false) }
    var refocusThemes by remember { mutableStateOf(false) }
    var pendingLanguageRestart by remember { mutableStateOf(false) }
    val context = LocalContext.current

    val strLanguageSystem = stringResource(R.string.appearance_language_system)
    val supportedLocales = remember(strLanguageSystem) {
        val tags = listOf(
            "en", "ru", "ar", "bg", "bs", "da", "de", "el", "es", "es-419", "hu", "fr", "in", "it",
            "no", "pl", "pt-PT", "pt-BR", "tr", "uk", "cs", "sk", "sl", "sq", "sr-Latn", "sv", "ta", "ro", "ja",
            "nl", "vi", "hi", "lt", "he", "zh-CN", "zh-TW", "bn", "hr"
        )
        listOf(null to strLanguageSystem) + tags.map { tag ->
            val locale = Locale.forLanguageTag(tag)
            tag to locale.getDisplayName(locale).replaceFirstChar { it.uppercase() }
        }.sortedBy { it.second }
    }
    var selectedTag by remember {
        mutableStateOf(
            context.getSharedPreferences("app_locale", android.content.Context.MODE_PRIVATE)
                .getString("locale_tag", null)?.takeIf { it.isNotEmpty() }
        )
    }
    val currentLocaleName = supportedLocales.firstOrNull { it.first == selectedTag }?.second ?: stringResource(R.string.appearance_language_system)
    val strRestartHint = stringResource(R.string.appearance_language_restart_hint)

    LaunchedEffect(pendingLanguageRestart, showLanguageDialog) {
        if (pendingLanguageRestart && !showLanguageDialog) {
            // Let the dialog window detach before recreating the Activity to avoid focus/window ANRs.
            delay(150)
            context.findActivity()?.recreate()
                ?: com.nuvio.tv.ui.components.ArcNotice.makeText(context, strRestartHint, Toast.LENGTH_LONG).show()
            pendingLanguageRestart = false
        }
    }

    val styleFocusRequesters = remember { SettingsUiStyle.entries.associateWith { FocusRequester() } }
    val firstThemeFocusRequester = remember { FocusRequester() }
    val customThemeFocusRequester = remember { FocusRequester() }
    LaunchedEffect(showCustomThemeDialog, uiState.availableThemes) {
        if (AppTheme.CUSTOM !in uiState.availableThemes) {
            val wasEditing = showCustomThemeDialog
            showCustomThemeDialog = false
            restoreCustomThemeFocus = false
            if (wasEditing) firstThemeFocusRequester.requestFocusAfterFrames()
        } else if (!showCustomThemeDialog && restoreCustomThemeFocus) {
            restoreCustomThemeFocus = false
            customThemeFocusRequester.requestFocusAfterFrames()
        }
    }
    val appliedSettingsUiStyle = NuvioTheme.settingsUiStyle
    LaunchedEffect(Unit) {
        if (viewModel.consumeStyleFocusRestore()) {
            styleFocusRequesters[appliedSettingsUiStyle]?.requestFocusAfterFrames()
        }
    }

    val pageState = rememberLazyListState()
    // After the language change recreates the screen the restored scroll would leave the first row unbuilt.
    val appliedLocaleTag = remember {
        context.getSharedPreferences("app_locale", android.content.Context.MODE_PRIVATE)
            .getString("locale_tag", null).orEmpty()
    }
    var pageLocaleTag by rememberSaveable { mutableStateOf(appliedLocaleTag) }
    if (pageLocaleTag != appliedLocaleTag) {
        pageLocaleTag = appliedLocaleTag
        pageState.requestScrollToItem(0)
    }
    val themeRowState = rememberLazyListState()
    val displayedThemes = remember(uiState.availableThemes) {
        uiState.availableThemes.sortedBy { if (it == AppTheme.GLASS) 0 else 1 }
    }
    val themeFocusRequesters = remember(displayedThemes) { displayedThemes.associateWith { FocusRequester() } }
    val themeRowEntry by remember(displayedThemes) {
        derivedStateOf {
            themeRowEntryIndex(
                displayedThemes.indexOf(uiState.selectedTheme),
                themeRowState.layoutInfo.visibleItemsInfo.map { it.index },
                displayedThemes.size
            )?.let { themeFocusRequesters[displayedThemes[it]] } ?: FocusRequester.Default
        }
    }
    var initialTheme by remember { mutableStateOf<AppTheme?>(null) }
    val settingsJump = LocalSettingsJump.current
    LaunchedEffect(uiState.themesLoaded) {
        if (!uiState.themesLoaded || initialTheme != null) return@LaunchedEffect
        initialTheme = uiState.selectedTheme
        val selectedIndex = displayedThemes.indexOf(initialTheme)
        if (selectedIndex < 0) return@LaunchedEffect
        // The colour row may sit below the screen in the page list and not be laid out yet; a suspending scroll
        // would wait for that and only then take focus, pulling it back up mid-scroll. This places it without waiting.
        themeRowState.requestScrollToItem(selectedIndex)
        if (settingsJump?.busy != true) initialFocusRequester?.requestFocusAfterFrames()
    }
    // Rows further down are built only as they come near the screen, so a search result walks the list to them.
    SettingsJumpScroll(pageState, SettingsCategory.APPEARANCE)
    // Back from Atmosphere's page: bring its row in so it can take the focus.
    LaunchedEffect(Unit) {
        if (isV2 && returnToAtmosphere) pageState.requestScrollToItem(APPEARANCE_ATMOSPHERE_ITEM)
    }
    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = pageState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "header") {
                SettingsDetailHeader(
                    title = stringResource(R.string.appearance_title),
                    subtitle = stringResource(R.string.appearance_subtitle)
                )
            }
            item(key = "v2_experience") {
                V2PreferenceControls(
                    V2PreferencePart.EXPERIENCE,
                    initialFocusRequester.takeIf { experienceRowTakesEntryFocus(isV2, returnToAtmosphere) }
                )
            }
            if (isV2) {
                item(key = "v2_quality") { V2PreferenceControls(V2PreferencePart.QUALITY) }
                item(key = "v2_scale") { V2PreferenceControls(V2PreferencePart.SCALE) }
            }
            item(key = "color_theme") {
                SettingsGroupCard(
                    modifier = Modifier.fillMaxWidth(),
                    title = stringResource(R.string.appearance_color_theme),
                    subtitle = stringResource(R.string.appearance_color_theme_subtitle)
                ) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        LazyRow(
                            state = themeRowState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .settingsOptionRow(themeRowEntry),
                            contentPadding = PaddingValues(horizontal = NuvioTheme.spacing.xs, vertical = NuvioTheme.spacing.xs),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            itemsIndexed(
                                items = displayedThemes,
                                key = { _, theme -> theme.name }
                            ) { themeIndex, theme ->
                                ThemeSwatchChip(
                                    theme = theme,
                                    customColors = uiState.customThemeColors,
                                    isSelected = theme == uiState.selectedTheme,
                                    onClick = {
                                        if (theme == AppTheme.CUSTOM) {
                                            restoreCustomThemeFocus = true
                                            showCustomThemeDialog = true
                                        } else {
                                            viewModel.onEvent(ThemeSettingsEvent.SelectTheme(theme))
                                        }
                                    },
                                    modifier = (
                                        themeFocusRequesters[theme]?.let { Modifier.focusRequester(it) } ?: Modifier
                                    ).then(
                                        if (themeIndex == 0) {
                                            Modifier.focusRequester(firstThemeFocusRequester)
                                        } else {
                                            Modifier
                                        }
                                    ).then(
                                        if (theme == AppTheme.CUSTOM) Modifier.focusRequester(customThemeFocusRequester)
                                        else Modifier
                                    ).then(
                                        if (theme == uiState.selectedTheme) {
                                            Modifier.settingsJumpAnchor(
                                                stringResource(R.string.appearance_color_theme),
                                                androidx.compose.foundation.shape.CircleShape
                                            )
                                        } else {
                                            Modifier
                                        }
                                    )
                                )
                            }
                            items(
                                items = uiState.lockedThemes,
                                key = { theme -> "locked_${theme.name}" }
                            ) { theme ->
                                ThemeSwatchChip(
                                    theme = theme,
                                    customColors = uiState.customThemeColors,
                                    isSelected = false,
                                    locked = true,
                                    onClick = { showSupportDialog = true }
                                )
                            }
                        }
                        SettingsHorizontalScrollIndicators(state = themeRowState)
                    }
                    if (LocalV2Appearance.current == null) {
                        SettingsToggleRow(
                            title = stringResource(R.string.appearance_amoled_mode),
                            subtitle = stringResource(R.string.appearance_amoled_mode_subtitle),
                            checked = uiState.amoledMode,
                            onToggle = {
                                viewModel.onEvent(ThemeSettingsEvent.ToggleAmoledMode(!uiState.amoledMode))
                            }
                        )
                        if (uiState.amoledMode) {
                            SettingsToggleRow(
                                title = stringResource(R.string.appearance_amoled_surfaces_mode),
                                subtitle = stringResource(R.string.appearance_amoled_surfaces_mode_subtitle),
                                checked = uiState.amoledSurfacesMode,
                                onToggle = {
                                    viewModel.onEvent(
                                        ThemeSettingsEvent.ToggleAmoledSurfacesMode(!uiState.amoledSurfacesMode)
                                    )
                                }
                            )
                        }
                        val pickerScope = rememberCoroutineScope()
                        val pickerAppearance by remember(context) {
                            com.nuvio.tv.data.local.V2AppearancePreferenceStore.flow(context)
                        }.collectAsState(initial = null)
                        pickerAppearance?.let { stored ->
                            SettingsToggleRow(
                                title = stringResource(R.string.v2_style_obsidian),
                                subtitle = stringResource(R.string.original_obsidian_subtitle),
                                checked = stored.originalObsidian,
                                onToggle = { pickerScope.launch {
                                    com.nuvio.tv.data.local.V2AppearancePreferenceStore.update(context) {
                                        it.copy(originalObsidian = !it.originalObsidian)
                                    }
                                } }
                            )
                            if (stored.originalObsidian) SettingsToggleRow(
                                title = stringResource(R.string.v2_obsidian_texture_title),
                                subtitle = stringResource(R.string.v2_obsidian_texture_subtitle),
                                checked = stored.obsidianTexture,
                                onToggle = { pickerScope.launch {
                                    com.nuvio.tv.data.local.V2AppearancePreferenceStore.update(context) {
                                        it.copy(obsidianTexture = !it.obsidianTexture)
                                    }
                                } }
                            )
                            SettingsToggleRow(
                                title = stringResource(R.string.profile_picker_posters_title),
                                subtitle = stringResource(R.string.profile_picker_posters_subtitle),
                                checked = stored.profilePickerPosters,
                                onToggle = { pickerScope.launch {
                                    com.nuvio.tv.data.local.V2AppearancePreferenceStore.update(context) {
                                        it.copy(profilePickerPosters = !it.profilePickerPosters)
                                    }
                                } }
                            )
                        }
                    }
                }
            }
            if (isV2) item(key = "atmosphere") {
                AtmosphereAppearanceRow(onOpen = onOpenAtmosphere, focusRequester = initialFocusRequester.takeIf { returnToAtmosphere })
            }
            item(key = "screensaver") {
                SettingsGroupCard(
                    modifier = Modifier.fillMaxWidth(),
                    title = stringResource(R.string.appearance_screensaver_group_title),
                    subtitle = stringResource(R.string.appearance_screensaver_group_subtitle)
                ) {
                    val ambientViewModel: AmbientModeSettingsViewModel = hiltViewModel()
                    val ambientEnabled = ambientViewModel.uiState.collectAsStateWithLifecycle().value.settings.enabled
                    val dimRuns = !(ambientEnabled && AMBIENT_BEFORE_OLED_DIM)
                    AmbientModeSettingsRows(ambientViewModel)
                    var showScreensaverTimeoutDialog by remember { mutableStateOf(false) }
                    var showScreensaverDimDialog by remember { mutableStateOf(false) }
                    SettingsToggleRow(
                        title = stringResource(R.string.appearance_screensaver_enabled),
                        subtitle = stringResource(R.string.appearance_screensaver_enabled_subtitle),
                        checked = uiState.screensaverEnabled,
                        enabled = dimRuns,
                        onToggle = {
                            viewModel.onEvent(ThemeSettingsEvent.ToggleScreensaver(!uiState.screensaverEnabled))
                        }
                    )
                    if (uiState.screensaverEnabled && dimRuns) {
                        SettingsActionRow(
                            title = stringResource(R.string.appearance_screensaver_timeout),
                            subtitle = stringResource(R.string.appearance_screensaver_timeout_subtitle),
                            value = stringResource(R.string.appearance_screensaver_timeout_option, uiState.screensaverTimeoutMinutes),
                            onClick = { showScreensaverTimeoutDialog = true }
                        )
                        SettingsActionRow(
                            title = stringResource(R.string.appearance_screensaver_dim),
                            subtitle = stringResource(R.string.appearance_screensaver_dim_subtitle),
                            value = stringResource(R.string.appearance_screensaver_dim_option, uiState.screensaverDimPercent),
                            onClick = { showScreensaverDimDialog = true }
                        )
                    }
                    if (showScreensaverTimeoutDialog) {
                        SettingsSingleChoiceDialog(
                            title = stringResource(R.string.appearance_screensaver_timeout),
                            options = listOf(2, 5, 10).map { minutes ->
                                SettingsPickerOption(
                                    minutes,
                                    stringResource(R.string.appearance_screensaver_timeout_option, minutes)
                                )
                            },
                            selectedValue = uiState.screensaverTimeoutMinutes,
                            onOptionSelected = { minutes ->
                                viewModel.onEvent(ThemeSettingsEvent.SelectScreensaverTimeout(minutes))
                                showScreensaverTimeoutDialog = false
                            },
                            onDismiss = { showScreensaverTimeoutDialog = false }
                        )
                    }
                    if (showScreensaverDimDialog) {
                        SettingsSingleChoiceDialog(
                            title = stringResource(R.string.appearance_screensaver_dim),
                            options = listOf(
                                SettingsPickerOption(
                                    50,
                                    stringResource(R.string.appearance_screensaver_dim_option, 50),
                                    stringResource(R.string.appearance_screensaver_dim_gentle)
                                ),
                                SettingsPickerOption(
                                    70,
                                    stringResource(R.string.appearance_screensaver_dim_option, 70),
                                    stringResource(R.string.appearance_screensaver_dim_balanced)
                                ),
                                SettingsPickerOption(
                                    85,
                                    stringResource(R.string.appearance_screensaver_dim_option, 85),
                                    stringResource(R.string.appearance_screensaver_dim_strong)
                                )
                            ),
                            selectedValue = uiState.screensaverDimPercent,
                            onOptionSelected = { percent ->
                                viewModel.onEvent(ThemeSettingsEvent.SelectScreensaverDim(percent))
                                showScreensaverDimDialog = false
                            },
                            onDismiss = { showScreensaverDimDialog = false }
                        )
                    }
                }
            }
            if (!isV2) item(key = "ui_scale") {
                SettingsGroupCard(
                    modifier = Modifier.fillMaxWidth(),
                    title = stringResource(R.string.ui_scale_title),
                    subtitle = stringResource(R.string.ui_scale_group_subtitle)
                ) {
                    val uiScaleContext = LocalContext.current
                    val uiScaleScope = rememberCoroutineScope()
                    val uiScalePercent by remember(uiScaleContext) {
                        com.nuvio.tv.data.local.UiScalePreference.flow(uiScaleContext)
                    }.collectAsState(initial = 100)
                    SliderSettingsItem(
                        title = stringResource(R.string.ui_scale_title),
                        value = uiScalePercent,
                        valueText = "$uiScalePercent%",
                        minValue = 85,
                        maxValue = 115,
                        step = 5,
                        onValueChange = { percent ->
                            uiScaleScope.launch {
                                com.nuvio.tv.data.local.UiScalePreference.set(uiScaleContext, percent)
                            }
                        },
                        onFocused = {}
                    )
                }
            }
            item(key = "launcher_artwork") {
                SettingsGroupCard(
                    modifier = Modifier.fillMaxWidth(),
                    title = stringResource(R.string.appearance_launcher_artwork),
                    subtitle = stringResource(R.string.appearance_launcher_artwork_subtitle)
                ) {
                    SettingsActionRow(
                        title = stringResource(R.string.appearance_app_icon_and_banner),
                        subtitle = stringResource(R.string.appearance_app_icon_and_banner_subtitle),
                        value = appIconState.selected.localizedName(),
                        enabled = appIconState.pending == null,
                        onClick = {
                            viewModel.onEvent(ThemeSettingsEvent.DismissAppIconFailure)
                            showAppIconDialog = true
                        }
                    )
                }
            }
            item(key = "font_language") {
                SettingsGroupCard(
                    modifier = Modifier.fillMaxWidth(),
                    title = stringResource(R.string.appearance_font_and_language),
                    subtitle = stringResource(R.string.appearance_font_and_language_subtitle)
                ) {
                    SettingsActionRow(
                        title = stringResource(R.string.appearance_font),
                        subtitle = stringResource(R.string.appearance_font_subtitle),
                        value = uiState.selectedFont.displayName,
                        onClick = { showFontDialog = true }
                    )
                    SettingsActionRow(
                        title = stringResource(R.string.appearance_language),
                        subtitle = stringResource(R.string.appearance_language_subtitle),
                        value = currentLocaleName,
                        onClick = { showLanguageDialog = true }
                    )
                }
            }
        }
        SettingsVerticalScrollIndicators(state = pageState)
    }

    if (showSupportDialog) {
        SupportNuvioDialog(
            onDismiss = { showSupportDialog = false },
            onSignIn = onNavigateToSignIn?.let { navigate ->
                {
                    showSupportDialog = false
                    navigate()
                }
            },
            onSuggestionsHidden = { refocusThemes = true }
        )
    }

    LaunchedEffect(refocusThemes) {
        if (refocusThemes) {
            firstThemeFocusRequester.requestFocusAfterFrames()
            refocusThemes = false
        }
    }

    if (showCustomThemeDialog && AppTheme.CUSTOM in uiState.availableThemes) {
        CustomThemeDialog(
            initialColors = uiState.customThemeColors,
            allowGradient = uiState.customThemeGradientEnabled,
            onSave = { colors ->
                viewModel.onEvent(ThemeSettingsEvent.SaveCustomTheme(colors))
                showCustomThemeDialog = false
            },
            onDismiss = { showCustomThemeDialog = false }
        )
    }

    if (showFontDialog) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.appearance_font_dialog_title),
            options = uiState.availableFonts.map { font ->
                SettingsPickerOption(font, font.displayName, titleFontFamily = getFontFamily(font))
            },
            selectedValue = uiState.selectedFont,
            onOptionSelected = { font ->
                viewModel.onEvent(ThemeSettingsEvent.SelectFont(font))
                showFontDialog = false
            },
            onDismiss = { showFontDialog = false },
            width = 400.dp,
            maxHeight = 280.dp
        )
    }

    if (showLanguageDialog) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.appearance_language_dialog_title),
            options = supportedLocales.map { (tag, name) ->
                SettingsPickerOption(tag, name)
            },
            selectedValue = selectedTag,
            onOptionSelected = { tag ->
                val previousTag = selectedTag
                val newTag = tag ?: ""
                context.getSharedPreferences("app_locale", android.content.Context.MODE_PRIVATE)
                    .edit().putString("locale_tag", newTag).apply()
                LocaleCache.localeTag = newTag
                selectedTag = tag
                showLanguageDialog = false
                if (previousTag != tag) {
                    pendingLanguageRestart = true
                }
            },
            onDismiss = { showLanguageDialog = false },
            width = 400.dp,
            maxHeight = 280.dp
        )
    }

    if (showAppIconDialog && appIconConfirmation == null) {
        AppIconPickerDialog(
            state = appIconState,
            initial = appIconLastPicked ?: appIconState.selected,
            onSelected = { option ->
                viewModel.onEvent(ThemeSettingsEvent.DismissAppIconFailure)
                appIconLastPicked = option
                if (option != appIconState.selected) {
                    appIconConfirmation = option
                }
            },
            onDismiss = {
                viewModel.onEvent(ThemeSettingsEvent.DismissAppIconFailure)
                appIconLastPicked = null
                showAppIconDialog = false
            }
        )
    }

    appIconConfirmation?.let { option ->
        AppIconChangeConfirmationDialog(
            choice = option,
            onConfirm = {
                appIconConfirmation = null
                if (viewModel.selectAppIcon(option)) {
                    // Reopen through the new launcher entry; home screens can take a few seconds to drop the old one.
                    val restart = context.packageManager.getLaunchIntentForPackage(context.packageName)
                        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    val reopened = restart != null && runCatching { context.startActivity(restart) }.isSuccess
                    context.findActivity()?.finishAffinity()
                    if (!reopened) Process.killProcess(Process.myPid())
                } else {
                    appIconLastPicked = null
                }
            },
            onDismiss = { appIconConfirmation = null }
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun ThemeSwatchChip(
    theme: AppTheme,
    customColors: CustomThemeColors,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    locked: Boolean = false
) {
    var isFocused by remember { mutableStateOf(false) }
    val palette = remember(theme, customColors) { ThemeColors.getColorPalette(theme, customColors) }
    val chipShape = RoundedCornerShape(if (isV2Settings()) 12.dp else 18.dp)
    val lockedLabel = stringResource(R.string.support_nuvio_theme_locked)
    val label = if (locked) "${theme.localizedName()}, $lockedLabel" else theme.localizedName()

    Card(
        onClick = onClick,
        modifier = modifier
            .width(96.dp)
            .settingsItemFocus(isFocused)
            .onFocusChanged { state ->
                val nowFocused = state.isFocused
                if (isFocused != nowFocused) {
                    isFocused = nowFocused
                }
            },
        colors = CardDefaults.colors(
            containerColor = settingsItemColor(NuvioTheme.colors.Background),
            focusedContainerColor = if (isV2Settings()) settingsFocusFillColor() else NuvioTheme.colors.Background
        ),
        border = CardDefaults.border(
            border = Border.None,
            focusedBorder = if (isV2Settings()) Border.None else Border(
                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                shape = chipShape
            )
        ),
        shape = CardDefaults.shape(chipShape),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clearAndSetSemantics {
                    contentDescription = label
                    role = Role.RadioButton
                    this.selected = isSelected
                }
                .padding(horizontal = NuvioTheme.spacing.sm, vertical = NuvioTheme.spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .then(if (theme == AppTheme.GLASS && isV2Settings()) Modifier
                        .background(Brush.linearGradient(listOf(Color.White.copy(alpha = .12f), Color.Transparent, Color.Black.copy(alpha = .10f))))
                        .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = .65f), Color.White.copy(alpha = .10f), Color.White.copy(alpha = .35f))), CircleShape)
                    else if (palette.cutFocusRing) Modifier.obsidianSwatch()
                    else Modifier.background(palette.accentBrush())),
                contentAlignment = Alignment.Center
            ) {
                if (locked) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(Color.Black.copy(alpha = 0.35f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else if (isSelected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = stringResource(R.string.cd_selected),
                        tint = if ((theme == AppTheme.GLASS && isV2Settings()) || palette.cutFocusRing) Color.White else palette.onSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(NuvioTheme.spacing.sm))

            Text(
                text = theme.localizedName(),
                style = MaterialTheme.typography.labelMedium,
                color = if (isFocused || isSelected) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
                maxLines = 1
            )
            if (locked) {
                Text(
                    text = lockedLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isFocused) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextTertiary,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun SettingsStyleOptionCard(
    style: SettingsUiStyle,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var isFocused by remember { mutableStateOf(false) }
    val cardShape = RoundedCornerShape(18.dp)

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
                shape = cardShape
            ) else Border.None,
            focusedBorder = Border(
                border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs),
                shape = cardShape
            )
        ),
        shape = CardDefaults.shape(cardShape),
        scale = CardDefaults.scale(focusedScale = 1f, pressedScale = 1f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(NuvioTheme.spacing.md)
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = style.localizedName(),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isFocused || isSelected) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
                    maxLines = 1,
                    modifier = Modifier.align(Alignment.CenterStart)
                )
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier
                            .size(16.dp)
                            .align(Alignment.CenterEnd)
                    )
                }
            }

            Spacer(modifier = Modifier.height(NuvioTheme.spacing.xxs))

            Text(
                text = style.localizedDescription(),
                style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.TextTertiary,
                maxLines = 2
            )
        }
    }
}

@Composable
private fun SettingsUiStyle.localizedName(): String = when (this) {
    SettingsUiStyle.CLASSIC -> stringResource(R.string.settings_style_classic)
    SettingsUiStyle.ZEN -> stringResource(R.string.settings_style_zen)
    SettingsUiStyle.HORIZON -> stringResource(R.string.settings_style_horizon)
}

@Composable
private fun SettingsUiStyle.localizedDescription(): String = when (this) {
    SettingsUiStyle.CLASSIC -> stringResource(R.string.settings_style_classic_desc)
    SettingsUiStyle.ZEN -> stringResource(R.string.settings_style_zen_desc)
    SettingsUiStyle.HORIZON -> stringResource(R.string.settings_style_horizon_desc)
}

@Composable
internal fun AppTheme.localizedName(): String = when (this) {
    AppTheme.CUSTOM -> stringResource(R.string.theme_color_custom)
    AppTheme.GOLD -> stringResource(R.string.theme_color_gold)
    AppTheme.JADE -> stringResource(R.string.theme_color_jade)
    AppTheme.ROSE_GOLD -> stringResource(R.string.theme_color_rose_gold)
    AppTheme.ARCTIC_BLUE -> stringResource(R.string.theme_color_arctic_blue)
    AppTheme.GRAPHITE -> stringResource(R.string.theme_color_graphite)
    AppTheme.CRIMSON -> stringResource(R.string.theme_color_crimson)
    AppTheme.OCEAN -> stringResource(R.string.theme_color_ocean)
    AppTheme.VIOLET -> stringResource(R.string.theme_color_violet)
    AppTheme.EMERALD -> stringResource(R.string.theme_color_emerald)
    AppTheme.AMBER -> stringResource(R.string.theme_color_amber)
    AppTheme.COPPER -> stringResource(R.string.theme_color_copper)
    AppTheme.ROSE -> stringResource(R.string.theme_color_rose)
    AppTheme.WHITE -> stringResource(R.string.theme_color_white)
    AppTheme.GLASS -> stringResource(R.string.theme_color_glass)
    AppTheme.OBSIDIAN -> stringResource(R.string.v2_style_obsidian)
}

/** The Obsidian accent shown as itself: black stone with the three-line cut edge it draws round focused items. */
private fun Modifier.obsidianSwatch(): Modifier = drawWithCache {
    val px = kotlin.math.round(2.dp.toPx() / com.nuvio.tv.ui.v2.components.ObsidianGlass.FocusLayers.size).coerceAtLeast(1f)
    val body = Brush.linearGradient(listOf(Color(0xFF1A1B1E), com.nuvio.tv.ui.v2.appearance.ObsidianBody, Color(0xFF0B0B0D)))
    val rings = com.nuvio.tv.ui.v2.components.ObsidianGlass.FocusLayers.mapIndexed { i, layer ->
        (size.minDimension / 2f - px * i - px / 2f) to layer.color.copy(alpha = layer.alpha)
    }
    val stroke = androidx.compose.ui.graphics.drawscope.Stroke(px)
    onDrawBehind {
        drawCircle(body)
        rings.forEach { (radius, color) -> drawCircle(color, radius = radius, style = stroke) }
    }
}
