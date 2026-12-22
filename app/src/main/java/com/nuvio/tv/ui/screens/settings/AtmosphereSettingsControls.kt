@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.annotation.StringRes
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
import com.nuvio.tv.core.atmosphere.AtmosphereCalendar
import com.nuvio.tv.core.atmosphere.AtmosphereClock
import com.nuvio.tv.core.atmosphere.AtmosphereSamples
import com.nuvio.tv.core.atmosphere.AtmosphereTryOut
import com.nuvio.tv.core.atmosphere.motion.AtmosMotions
import com.nuvio.tv.domain.model.AtmosphereAmount
import com.nuvio.tv.domain.model.AtmosphereMode
import com.nuvio.tv.domain.model.AtmosphereSettings
import com.nuvio.tv.domain.model.AtmosphereTheme
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.atmosphere.LocalAtmosphere
import com.nuvio.tv.ui.v2.atmosphere.LocalAtmosphereSettings
import com.nuvio.tv.ui.v2.atmosphere.roomForBackgroundSound
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.ZoneId
import java.time.format.FormatStyle
import java.util.Locale

@StringRes
internal fun AtmosphereTheme.titleRes(): Int = when (this) {
    AtmosphereTheme.CHRISTMAS -> R.string.atmosphere_theme_christmas
    AtmosphereTheme.NEW_YEAR -> R.string.atmosphere_theme_new_year
    AtmosphereTheme.SPOOKY -> R.string.atmosphere_theme_spooky
    AtmosphereTheme.LUNAR_NEW_YEAR -> R.string.atmosphere_theme_lunar_new_year
    AtmosphereTheme.VALENTINES -> R.string.atmosphere_theme_valentines
    AtmosphereTheme.EASTER -> R.string.atmosphere_theme_easter
    AtmosphereTheme.STORM -> R.string.atmosphere_theme_storm
    AtmosphereTheme.COSY -> R.string.atmosphere_theme_cosy
    AtmosphereTheme.CINEMA -> R.string.atmosphere_theme_cinema
    AtmosphereTheme.SAKURA -> R.string.atmosphere_theme_sakura
    AtmosphereTheme.NEON -> R.string.atmosphere_theme_neon
    AtmosphereTheme.NOIR -> R.string.atmosphere_theme_noir
    AtmosphereTheme.BIOLUMINESCENT -> R.string.atmosphere_theme_bioluminescent
}

@StringRes
internal fun AtmosphereTheme.whenRes(): Int? = when (this) {
    AtmosphereTheme.CHRISTMAS -> R.string.atmosphere_when_christmas
    AtmosphereTheme.NEW_YEAR -> R.string.atmosphere_when_new_year
    AtmosphereTheme.SPOOKY -> R.string.atmosphere_when_spooky
    AtmosphereTheme.LUNAR_NEW_YEAR -> R.string.atmosphere_when_lunar_new_year
    AtmosphereTheme.VALENTINES -> R.string.atmosphere_when_valentines
    AtmosphereTheme.EASTER -> R.string.atmosphere_when_easter
    else -> null
}

/**
 * Settings sends focus that lands in the options back to the menu unless the viewer was in the options. A tried
 * theme's row coming back is the viewer's place in the options, so that focus stays.
 */
internal fun optionsFocusGoesToMenu(optionsHaveFocus: Boolean, viewerWasInOptions: Boolean, heldRowReturning: Boolean): Boolean =
    optionsHaveFocus && !viewerWasInOptions && !heldRowReturning

/** The sample does no work at all while the page scrolls or the section is out of use, and returns when both are over. */
internal fun atmosphereSampleStopped(running: Boolean, pageScrolling: Boolean): Boolean = !running || pageScrolling

/**
 * What the section draws from: its own reading once that has arrived, before that the settings the app read at
 * start, so the first frame already has the right rows. Null means neither is there yet.
 */
internal fun atmosphereSectionSettings(own: AtmosphereSettings?, readAtStart: AtmosphereSettings?): AtmosphereSettings? =
    own ?: readAtStart

/** The page opens on its own when Settings comes back from trying a theme on Home. */
internal fun atmospherePageWanted(triedThemeWaiting: Boolean): Boolean = triedThemeWaiting

/** Appearance's one Atmosphere row: what is on, and OK opens Atmosphere's own page. */
@Composable
internal fun AtmosphereAppearanceRow(
    onOpen: () -> Unit,
    focusRequester: FocusRequester?,
    viewModel: AtmosphereSettingsViewModel = hiltViewModel()
) {
    LocalV2Appearance.current ?: return
    val own by viewModel.settings.collectAsStateWithLifecycle()
    val settings = atmosphereSectionSettings(own, LocalAtmosphereSettings.current)
    val value = atmosphereRowValue(
        mode = settings?.mode,
        off = stringResource(R.string.atmosphere_mode_off),
        specialDays = stringResource(R.string.atmosphere_mode_special_days),
        always = stringResource(R.string.atmosphere_value_always, stringResource((settings?.alwaysTheme ?: AtmosphereTheme.STORM).titleRes()))
    )
    SettingsGroupCard(title = stringResource(R.string.atmosphere_title)) {
        SettingsActionRow(
            title = stringResource(R.string.atmosphere_title),
            subtitle = stringResource(
                if (AtmosMotions.decorationsReady()) R.string.atmosphere_subtitle else R.string.atmosphere_subtitle_home
            ),
            value = value,
            onClick = onOpen,
            modifier = if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier
        )
    }
}

/**
 * Atmosphere's own page: the large sample fixed at the top with the main choices beside it, then one row of theme
 * tiles and the switches that follow from the choices. Only the part under the sample scrolls.
 */
@Composable
internal fun AtmospherePage(
    initialFocusRequester: FocusRequester?,
    viewModel: AtmosphereSettingsViewModel = hiltViewModel()
) {
    val appearance = LocalV2Appearance.current ?: return
    val own by viewModel.settings.collectAsStateWithLifecycle()
    val settings = atmosphereSectionSettings(own, LocalAtmosphereSettings.current)
    val profileName by viewModel.profileName.collectAsStateWithLifecycle()
    val lowerState = rememberLazyListState()
    SettingsJumpScroll(lowerState, SettingsCategory.APPEARANCE)

    val tiles = remember { AtmosphereTheme.entries.associateWith { FocusRequester() } }
    var tileWithFocus by remember { mutableStateOf<AtmosphereTheme?>(null) }
    // Measured by the tile row, kept here: the row is a lazy item and comes and goes as the page scrolls.
    var tileStillPx by remember { mutableIntStateOf(0) }
    val zoneSouthern = remember { AtmosphereCalendar.southern(ZoneId.systemDefault(), Locale.getDefault().country) }
    val southern = LocalAtmosphere.current?.active?.southern ?: zoneSouthern
    val stills = rememberAtmosphereTileStills(first = settings?.alwaysTheme ?: AtmosphereTheme.STORM, southern = southern, widthPx = tileStillPx)
    // S2: the sample moves only while the viewer is on this page, not on the menu or in a picker.
    var focusInPage by remember { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    val onPicking: (Boolean) -> Unit = remember { { picking = it } }
    LaunchedEffect(Unit) {
        val theme = viewModel.takeTriedTheme() ?: return@LaunchedEffect
        val tile = tiles.getValue(theme)
        val pressesBefore = viewModel.keyPresses
        val started = SystemClock.uptimeMillis()
        val back = AtmosphereTryOut.FocusReturn()
        var asked = 0
        var step = AtmosphereTryOut.FocusReturn.Step.ASK
        while (true) {
            withFrameNanos { }
            step = back.frame(tileWithFocus == theme, viewModel.keyPresses != pressesBefore, SystemClock.uptimeMillis() - started)
            if (step == AtmosphereTryOut.FocusReturn.Step.ASK) {
                asked++
                runCatching { tile.requestFocus() }
            } else if (step != AtmosphereTryOut.FocusReturn.Step.WATCH) {
                break
            }
        }
        viewModel.focusReturnDone()
        Log.i("Atmosphere", "after the try: focus sent to the ${theme.code} tile, $step, asked $asked times")
    }

    val mode = settings?.mode
    val today = LocalAtmosphere.current?.active?.theme
    val resting = when {
        settings == null -> AtmosphereTheme.STORM
        mode != AtmosphereMode.SPECIAL_DAYS -> settings.alwaysTheme
        today != null && today.specialDay -> today
        else -> AtmosphereTheme.specialDays.firstOrNull { it !in settings.skippedSpecialDays } ?: AtmosphereTheme.CHRISTMAS
    }
    // The focused tile is only read by the settle below, so moving along the row recomposes nothing here.
    val focused = remember { mutableStateOf<AtmosphereTheme?>(null) }
    val restingNow = rememberUpdatedState(resting)
    val shown = remember { mutableStateOf(resting) }
    LaunchedEffect(focused) {
        snapshotFlow { focused.value ?: restingNow.value }.collectLatest { wanted ->
            if (wanted != shown.value) {
                delay(PREVIEW_SETTLE_MS)
                shown.value = wanted
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().onFocusChanged { focusInPage = it.hasFocus }) {
        val topMost = maxHeight * ATMOSPHERE_TOP_SHARE
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)) {
            SettingsGroupCard(
                // The live sample draws inside this card.
                clipContent = true,
                title = stringResource(R.string.atmosphere_title),
                subtitle = if (mode == AtmosphereMode.OFF) stringResource(R.string.atmosphere_off_hint) else null
            ) {
                Row(
                    modifier = Modifier.heightIn(max = topMost),
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(0.42f)
                            .verticalScroll(rememberScrollState())
                            .focusProperties { end = FocusRequester.Cancel }
                    ) {
                        AtmosphereChoiceRow(
                            title = stringResource(R.string.atmosphere_title),
                            subtitle = null,
                            selected = mode,
                            options = listOf<Pair<AtmosphereMode?, String>>(
                                AtmosphereMode.OFF to stringResource(R.string.atmosphere_mode_off),
                                AtmosphereMode.SPECIAL_DAYS to stringResource(R.string.atmosphere_mode_special_days),
                                AtmosphereMode.ALWAYS to stringResource(R.string.atmosphere_mode_always)
                            ),
                            rowFocus = initialFocusRequester,
                            onPicking = onPicking,
                            onSelect = { picked -> picked?.let(viewModel::setMode) }
                        )
                        if (settings != null && mode != AtmosphereMode.OFF) {
                            AtmosphereChoiceRow(
                                title = stringResource(R.string.atmosphere_amount_title),
                                subtitle = stringResource(R.string.atmosphere_amount_subtitle),
                                selected = settings.amount,
                                options = listOf(
                                    AtmosphereAmount.LESS to stringResource(R.string.atmosphere_amount_less),
                                    AtmosphereAmount.NORMAL to stringResource(R.string.atmosphere_amount_normal),
                                    AtmosphereAmount.MORE to stringResource(R.string.atmosphere_amount_more)
                                ),
                                onPicking = onPicking,
                                onSelect = viewModel::setAmount
                            )
                            AtmosphereLessFlashingRow(settings.lessFlashing, viewModel::setLessFlashing)
                        }
                    }
                    if (settings != null) {
                        AtmosphereFollowingPreview(
                            shown = shown,
                            settings = settings,
                            profileName = profileName,
                            running = { focusInPage && !picking },
                            paused = { lowerState.isScrollInProgress },
                            modifier = Modifier
                                .weight(0.58f, fill = false)
                                .aspectRatio(16f / 9f)
                        )
                    }
                }
            }
            LazyColumn(
                state = lowerState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
            ) {
                if (settings != null) {
                    item(key = "themes") {
                        // On special days, OK on a tile switches to Always: the card's own hint line says so.
                        SettingsGroupCard(
                            title = stringResource(R.string.atmosphere_theme_label),
                            subtitle = if (mode == AtmosphereMode.SPECIAL_DAYS) stringResource(R.string.atmosphere_tile_special_days_hint) else null
                        ) {
                            AtmosphereThemeTileRow(
                                settings, tiles, stills,
                                onStillSize = { tileStillPx = it },
                                onTileFocused = { focused.value = it },
                                onTileFocusChanged = { theme, has -> if (has) tileWithFocus = theme else if (tileWithFocus == theme) tileWithFocus = null },
                                viewModel = viewModel
                            )
                        }
                    }
                    if (mode != AtmosphereMode.OFF) item(key = "switches") {
                        SettingsGroupCard {
                            AtmosphereOptionRows(settings, viewModel, appearance.introSoundEnabled, appearance.introAnimationEnabled)
                        }
                    }
                    if (mode == AtmosphereMode.SPECIAL_DAYS) item(key = "special_days") {
                        SettingsGroupCard(title = stringResource(R.string.atmosphere_group_special_days)) {
                            AtmosphereTheme.specialDays.filter(AtmosMotions::has).forEach { theme ->
                                val enabled = theme !in settings.skippedSpecialDays
                                SettingsToggleRow(
                                    title = stringResource(theme.titleRes()),
                                    subtitle = theme.whenRes()?.let { stringResource(it) },
                                    checked = enabled,
                                    onToggle = { viewModel.setSpecialDayEnabled(theme, !enabled) }
                                )
                            }
                        }
                    }
                }
                if (BuildConfig.IS_DEBUG_BUILD) item(key = "pretend") {
                    SettingsGroupCard { AtmospherePretendDateRow(viewModel, onPicking) }
                }
            }
        }
    }
}

/** The fixed top part never takes more than this share of the page, so the tiles always have room below it. */
private const val ATMOSPHERE_TOP_SHARE = 0.55f

/** All eleven themes in one sideways row. OK picks one, holding OK tries it on Home. */
@Composable
private fun AtmosphereThemeTileRow(
    settings: AtmosphereSettings,
    tiles: Map<AtmosphereTheme, FocusRequester>,
    stills: Map<AtmosphereTheme, State<AtmosphereTileStill?>>,
    onStillSize: (Int) -> Unit,
    onTileFocused: (AtmosphereTheme) -> Unit,
    onTileFocusChanged: (AtmosphereTheme, Boolean) -> Unit,
    viewModel: AtmosphereSettingsViewModel
) {
    val always = settings.mode == AtmosphereMode.ALWAYS
    val scroll = rememberScrollState()
    val gap = NuvioTheme.spacing.sm
    val fallback = tiles.getValue(settings.alwaysTheme)
    val modifiers = remember(tiles) {
        AtmosphereTheme.entries.associateWith { theme ->
            Modifier
                .onFocusChanged { onTileFocusChanged(theme, it.hasFocus) }
                .focusRequester(tiles.getValue(theme))
                .holdOk { viewModel.tryOnHome(theme) }
        }
    }
    val themeLabel = stringResource(R.string.atmosphere_theme_label)
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val tileWidth = (maxWidth - gap * (VISIBLE_TILES - 1)) / (VISIBLE_TILES + PEEK_OF_NEXT_TILE)
        val thumbPx = with(LocalDensity.current) { (tileWidth - NuvioTheme.spacing.sm * 2).roundToPx() }
        LaunchedEffect(thumbPx) { onStillSize(thumbPx) }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .settingsJumpAnchor(themeLabel, settingsItemShape())
                .horizontalScroll(scroll)
                .settingsOptionRow(fallback)
                .padding(vertical = NuvioTheme.spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(gap)
        ) {
            AtmosphereTileOrder.filter(AtmosMotions::has).forEach { theme ->
                AtmosphereThemeTile(
                    theme = theme,
                    still = stills.getValue(theme),
                    chosen = always && theme == settings.alwaysTheme,
                    width = tileWidth,
                    onClick = { viewModel.chooseTheme(theme, turnOnAlways = atmosphereTileTurnsOnAlways(settings.mode)) },
                    onFocused = { onTileFocused(theme) },
                    modifier = modifiers.getValue(theme)
                )
            }
        }
    }
}

private const val VISIBLE_TILES = 5
private const val PEEK_OF_NEXT_TILE = 0.5f

/** The one place that reads which theme is shown, so a new theme redraws the sample and not the page. */
@Composable
private fun AtmosphereFollowingPreview(
    shown: State<AtmosphereTheme>,
    settings: AtmosphereSettings,
    profileName: String,
    running: () -> Boolean,
    paused: () -> Boolean,
    modifier: Modifier
) {
    AtmosphereSamplePreview(
        settings = settings,
        theme = shown.value,
        profileName = profileName,
        effects = true,
        running = running,
        paused = paused,
        modifier = modifier
    )
}

@Composable
private fun AtmosphereOptionRows(
    settings: AtmosphereSettings,
    viewModel: AtmosphereSettingsViewModel,
    introSound: Boolean,
    introAnimation: Boolean
) {
    if (AtmosMotions.soundReady()) {
        if (AtmosMotions.openingSoundReady()) {
            SettingsToggleRow(
                title = stringResource(R.string.atmosphere_opening_sound_title),
                subtitle = stringResource(R.string.atmosphere_opening_sound_subtitle),
                checked = settings.openingSound && introSound && introAnimation,
                enabled = introSound && introAnimation,
                onToggle = { viewModel.setOpeningSound(!settings.openingSound) }
            )
        }
        SettingsToggleRow(
            title = stringResource(R.string.atmosphere_moment_sounds_title),
            subtitle = stringResource(R.string.atmosphere_moment_sounds_subtitle),
            checked = settings.momentSounds && introSound,
            enabled = introSound,
            onToggle = { viewModel.setMomentSounds(!settings.momentSounds) }
        )
        val context = LocalContext.current
        val roomForBackground = remember(context) { context.roomForBackgroundSound() }
        if (AtmosMotions.backgroundSoundReady() && roomForBackground) {
            SettingsToggleRow(
                title = stringResource(R.string.atmosphere_background_sound_title),
                subtitle = stringResource(R.string.atmosphere_background_sound_subtitle),
                checked = settings.backgroundSound,
                onToggle = { viewModel.setBackgroundSound(!settings.backgroundSound) }
            )
        }
    }
    if (settings.mode == AtmosphereMode.SPECIAL_DAYS || settings.alwaysTheme.specialDay) {
        SettingsToggleRow(
            title = stringResource(R.string.atmosphere_greeting_title),
            subtitle = stringResource(R.string.atmosphere_greeting_subtitle),
            checked = settings.greeting,
            onToggle = { viewModel.setGreeting(!settings.greeting) }
        )
    }
    if (AtmosMotions.decorationsReady()) {
        SettingsToggleRow(
            title = stringResource(R.string.atmosphere_decorations_title),
            subtitle = stringResource(R.string.atmosphere_decorations_subtitle),
            checked = settings.avatarDecorations,
            onToggle = { viewModel.setAvatarDecorations(!settings.avatarDecorations) }
        )
    }
}

/** Test builds only: a date and time to look at any special day now. Held in memory, never saved. */
@Composable
private fun AtmospherePretendDateRow(viewModel: AtmosphereSettingsViewModel, onPicking: (Boolean) -> Unit) {
    val shift by viewModel.pretendedMinutes.collectAsStateWithLifecycle()
    var chosen by remember { mutableStateOf<LocalDateTime?>(null) }
    val format = remember { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT) }
    val moments = remember { AtmosphereSamples.moments(LocalDate.now()) }
    val options = listOf<Pair<LocalDateTime?, String>>(null to stringResource(R.string.atmosphere_pretend_real)) +
        moments.map { (theme, at) ->
            at to listOfNotNull(format.format(at), theme?.let { stringResource(it.titleRes()) }).joinToString(", ")
        }
    val pretendTitle = stringResource(R.string.atmosphere_pretend_title)
    AtmosphereChoiceRow(
        title = pretendTitle,
        subtitle = stringResource(R.string.atmosphere_pretend_subtitle),
        selected = chosen.takeIf { shift != 0L },
        options = options,
        value = if (shift == 0L) null else format.format(AtmosphereClock.now()),
        onPicking = onPicking,
        onSelect = {
            chosen = it
            viewModel.pretendDate(it)
        }
    )
}

private const val PREVIEW_SETTLE_MS = 220L

/** OK held down, as the system reports it. The rest of that press is taken away before it can click anything. */
private fun Modifier.holdOk(onHold: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    val ok = event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.NumPadEnter
    if (ok && event.type == KeyEventType.KeyDown && event.nativeKeyEvent.isLongPress) {
        onHold()
        true
    } else {
        false
    }
}

@Composable
private fun AtmosphereLessFlashingRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingsToggleRow(
        title = stringResource(R.string.atmosphere_less_flashing_title),
        subtitle = stringResource(R.string.atmosphere_less_flashing_subtitle),
        checked = checked,
        onToggle = { onChange(!checked) },
        titleMaxLines = 2
    )
}

/**
 * The page's left column is narrow beside the sample: with long translations or a large interface scale the title
 * and the value no longer fit on one line, so the value goes under the title instead of cutting the title short, and
 * both may take a second line.
 */
@Composable
private fun valueMovesUnder(title: String, value: String?, width: Int): Boolean {
    if (value.isNullOrBlank() || width <= 0) return false
    val measurer = rememberTextMeasurer()
    val titleStyle = MaterialTheme.typography.bodyLarge
    val valueStyle = MaterialTheme.typography.labelLarge
    val chrome = with(LocalDensity.current) { (16.dp * 2 + 10.dp * 2 + 18.dp).roundToPx() }
    val titleWidth = remember(title, titleStyle) { measurer.measure(title, titleStyle, maxLines = 1).size.width }
    val valueWidth = remember(value, valueStyle) { measurer.measure(value, valueStyle, maxLines = 1).size.width }
    return titleWidth + valueWidth + chrome > width
}

@Composable
private fun <T> AtmosphereChoiceRow(
    title: String,
    subtitle: String?,
    selected: T,
    options: List<Pair<T, String>>,
    value: String? = null,
    rowFocus: FocusRequester? = null,
    onPicking: (Boolean) -> Unit = {},
    onSelect: (T) -> Unit
) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    val ownFocus = remember { FocusRequester() }
    val focus = rowFocus ?: ownFocus
    val dismiss: () -> Unit = {
        open = false
        onPicking(false)
        scope.launch {
            repeat(2) { withFrameNanos { } }
            runCatching { focus.requestFocus() }
        }
    }
    val shown = value ?: options.firstOrNull { it.first == selected }?.second
    BoxWithConstraints {
        val under = valueMovesUnder(title, shown, constraints.maxWidth)
        SettingsActionRow(
            title = title,
            subtitle = subtitle,
            subtitleContent = if (under) {
                { focused, alpha ->
                    Column {
                        Text(
                            text = shown.orEmpty(),
                            style = MaterialTheme.typography.labelLarge,
                            color = settingsRowText(NuvioTheme.colors.TextSecondary.copy(alpha = alpha), focused, secondary = true),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!subtitle.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(NuvioTheme.spacing.xxs))
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = settingsRowText(NuvioTheme.colors.TextSecondary.copy(alpha = alpha), focused, secondary = true),
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            } else null,
            modifier = Modifier.focusRequester(focus),
            value = if (under) null else shown,
            titleMaxLines = if (under) 2 else 1,
            onClick = {
                open = true
                onPicking(true)
            }
        )
    }
    if (open) {
        SettingsSingleChoiceDialog(
            title = title,
            options = options.map { SettingsPickerOption(it.first, it.second) },
            selectedValue = selected,
            onOptionSelected = { value -> onSelect(value); dismiss() },
            onDismiss = dismiss
        )
    }
}
