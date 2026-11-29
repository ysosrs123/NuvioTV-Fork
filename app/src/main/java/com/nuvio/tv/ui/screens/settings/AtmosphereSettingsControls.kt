@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.annotation.StringRes
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.BuildConfig
import com.nuvio.tv.R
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
import java.time.format.FormatStyle
import kotlin.math.roundToInt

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

/** Appearance puts the focus on its own first row unless a search result or a tried theme's row is about to take it. */
internal fun appearanceTakesFirstFocus(searchLanding: Boolean, triedThemeWaiting: Boolean): Boolean =
    !searchLanding && !triedThemeWaiting

@Composable
internal fun AtmosphereSettingsControls(
    pageScrolling: () -> Boolean = { false },
    viewModel: AtmosphereSettingsViewModel = hiltViewModel()
) {
    val appearance = LocalV2Appearance.current ?: return
    val own by viewModel.settings.collectAsStateWithLifecycle()
    val settings = atmosphereSectionSettings(own, LocalAtmosphereSettings.current)
    var focusInside by remember { mutableStateOf(false) }
    var visited by remember { mutableStateOf(false) }
    SettingsGroupCard(
        modifier = Modifier.onFocusChanged {
            focusInside = it.hasFocus
            if (it.hasFocus) visited = true
        },
        title = stringResource(R.string.atmosphere_title),
        subtitle = if (settings?.mode == AtmosphereMode.OFF) stringResource(R.string.atmosphere_off_hint) else null
    ) {
        AtmosphereChoiceRow(
            title = stringResource(R.string.atmosphere_title),
            subtitle = stringResource(
                if (AtmosMotions.decorationsReady()) R.string.atmosphere_subtitle else R.string.atmosphere_subtitle_home
            ),
            selected = settings?.mode,
            options = listOf<Pair<AtmosphereMode?, String>>(
                AtmosphereMode.OFF to stringResource(R.string.atmosphere_mode_off),
                AtmosphereMode.SPECIAL_DAYS to stringResource(R.string.atmosphere_mode_special_days),
                AtmosphereMode.ALWAYS to stringResource(R.string.atmosphere_mode_always)
            ),
            onSelect = { mode -> mode?.let(viewModel::setMode) }
        )
        if (settings != null) {
            AtmosphereThemeChooser(settings, viewModel, effects = visited, running = { focusInside }, paused = pageScrolling)
            if (settings.mode != AtmosphereMode.OFF) {
                AtmosphereOptionRows(settings, viewModel, appearance.introSoundEnabled, appearance.introAnimationEnabled)
            }
        }
        if (BuildConfig.IS_DEBUG_BUILD) AtmospherePretendDateRow(viewModel)
    }
}

/** The themes on one side and one large sample Home on the other, which shows the theme under the focus. */
@Composable
private fun AtmosphereThemeChooser(
    settings: AtmosphereSettings,
    viewModel: AtmosphereSettingsViewModel,
    effects: Boolean,
    running: () -> Boolean,
    paused: () -> Boolean
) {
    val profileName by viewModel.profileName.collectAsStateWithLifecycle()
    val rows = remember { AtmosphereTheme.entries.associateWith { FocusRequester() } }
    var rowWithFocus by remember { mutableStateOf<AtmosphereTheme?>(null) }
    var returningTo by remember { mutableStateOf<AtmosphereTheme?>(null) }
    val intoView = remember { BringIntoViewRequester() }
    LaunchedEffect(Unit) {
        val theme = viewModel.takeTriedTheme() ?: return@LaunchedEffect
        val row = rows.getValue(theme)
        returningTo = theme
        val pressesBefore = viewModel.keyPresses
        val started = SystemClock.uptimeMillis()
        val back = AtmosphereTryOut.FocusReturn()
        var asked = 0
        var step = AtmosphereTryOut.FocusReturn.Step.ASK
        while (true) {
            withFrameNanos { }
            step = back.frame(rowWithFocus == theme, viewModel.keyPresses != pressesBefore, SystemClock.uptimeMillis() - started)
            if (step == AtmosphereTryOut.FocusReturn.Step.ASK) {
                if (asked == 0) launch { runCatching { intoView.bringIntoView() } }
                asked++
                runCatching { row.requestFocus() }
            } else if (step != AtmosphereTryOut.FocusReturn.Step.WATCH) {
                break
            }
        }
        returningTo = null
        viewModel.focusReturnDone()
        Log.i("Atmosphere", "after the try: focus sent to the ${theme.code} row, $step, asked $asked times")
    }
    val rowModifiers = remember(returningTo) {
        AtmosphereTheme.entries.associateWith { theme ->
            Modifier
                .then(if (theme == returningTo) Modifier.bringIntoViewRequester(intoView) else Modifier)
                .onFocusChanged {
                    if (it.hasFocus) rowWithFocus = theme else if (rowWithFocus == theme) rowWithFocus = null
                }
                .focusRequester(rows.getValue(theme))
                .holdOk { viewModel.tryOnHome(theme) }
        }
    }
    val anyTime = remember { AtmosphereTheme.anyTime.filter(AtmosMotions::has) }
    val specialDays = remember { AtmosphereTheme.specialDays.filter(AtmosMotions::has) }
    val off = settings.mode == AtmosphereMode.OFF
    val always = settings.mode == AtmosphereMode.ALWAYS
    val allEleven = off || always
    val today = LocalAtmosphere.current?.active?.theme
    val resting = when {
        allEleven -> settings.alwaysTheme
        today != null && today.specialDay -> today
        else -> specialDays.firstOrNull { it !in settings.skippedSpecialDays } ?: AtmosphereTheme.CHRISTMAS
    }
    // The focused theme is only read by the settle below, so moving through the list recomposes nothing here.
    val focused = remember(allEleven) { mutableStateOf<AtmosphereTheme?>(null) }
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
    val onRowFocused = remember(focused) { { theme: AtmosphereTheme -> focused.value = theme } }
    val onChoose = remember(viewModel) { { theme: AtmosphereTheme, whileOff: Boolean -> viewModel.chooseTheme(theme, whileOff) } }
    val onSkip = remember(viewModel) { { theme: AtmosphereTheme, enabled: Boolean -> viewModel.setSpecialDayEnabled(theme, enabled) } }

    var rowHeight by remember { mutableIntStateOf(0) }
    var previewHeight by remember { mutableIntStateOf(0) }
    var scrolledPast by remember { mutableFloatStateOf(0f) }
    var onScreen by remember { mutableStateOf(false) }
    val seenBefore = remember { AtmosphereListPlace() }
    val inset = with(LocalDensity.current) { NuvioTheme.spacing.xs.roundToPx() }
    val listModifier = remember {
        Modifier
            .fillMaxWidth()
            .onSizeChanged { rowHeight = it.height }
            .onGloballyPositioned { row ->
                val seen = row.boundsInRoot()
                val place = seenBefore.moved(seen.height > 0f, (seen.top - row.positionInRoot().y).coerceAtLeast(0f))
                if (place and AtmosphereListPlace.ON_SCREEN_CHANGED != 0) onScreen = seenBefore.onScreen
                if (place and AtmosphereListPlace.SCROLLED_PAST_CHANGED != 0) scrolledPast = seenBefore.scrolledPast
            }
    }
    val previewRunning = remember(running) { { onScreen && running() } }

    Row(modifier = listModifier, horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
        Column(modifier = Modifier.weight(0.38f)) {
            if (allEleven) {
                AtmosphereGroupLabel(stringResource(R.string.atmosphere_group_any_time))
                anyTime.forEach { theme ->
                    AtmosphereThemeChoice(theme, always && theme == settings.alwaysTheme, off, rowModifiers.getValue(theme), onChoose, onRowFocused)
                }
            }
            AtmosphereGroupLabel(stringResource(R.string.atmosphere_group_special_days))
            specialDays.forEach { theme ->
                if (allEleven) {
                    AtmosphereThemeChoice(theme, always && theme == settings.alwaysTheme, off, rowModifiers.getValue(theme), onChoose, onRowFocused)
                } else {
                    AtmosphereSpecialDayRow(theme, theme !in settings.skippedSpecialDays, rowModifiers.getValue(theme), onSkip, onRowFocused)
                }
            }
        }
        AtmosphereFollowingPreview(
            shown = shown,
            settings = settings,
            profileName = profileName,
            effects = effects,
            running = previewRunning,
            paused = paused,
            modifier = Modifier
                .weight(0.62f)
                .aspectRatio(16f / 9f)
                .onSizeChanged { previewHeight = it.height }
                .offset {
                    val room = (rowHeight - previewHeight).coerceAtLeast(0)
                    val wantedTop = if (scrolledPast > 0f) scrolledPast.roundToInt() + inset else 0
                    IntOffset(0, wantedTop.coerceAtMost(room))
                }
        )
    }
}

/** Where the theme list sits in the page, kept so a scroll frame that changes nothing writes no state. */
internal class AtmosphereListPlace {
    var onScreen = false
        private set
    var scrolledPast = 0f
        private set

    fun moved(onScreenNow: Boolean, scrolledPastNow: Float): Int {
        var changed = 0
        if (onScreenNow != onScreen) {
            onScreen = onScreenNow
            changed = changed or ON_SCREEN_CHANGED
        }
        if (scrolledPastNow != scrolledPast) {
            scrolledPast = scrolledPastNow
            changed = changed or SCROLLED_PAST_CHANGED
        }
        return changed
    }

    companion object {
        const val ON_SCREEN_CHANGED = 1
        const val SCROLLED_PAST_CHANGED = 2
    }
}

/** The one place that reads which theme is shown, so a new theme redraws the sample and not the list. */
@Composable
private fun AtmosphereFollowingPreview(
    shown: State<AtmosphereTheme>,
    settings: AtmosphereSettings,
    profileName: String,
    effects: Boolean,
    running: () -> Boolean,
    paused: () -> Boolean,
    modifier: Modifier
) {
    AtmosphereSamplePreview(
        settings = settings,
        theme = shown.value,
        profileName = profileName,
        effects = effects,
        running = running,
        paused = paused,
        modifier = modifier
    )
}

@Composable
private fun AtmosphereSpecialDayRow(
    theme: AtmosphereTheme,
    enabled: Boolean,
    modifier: Modifier,
    onSkip: (AtmosphereTheme, Boolean) -> Unit,
    onFocused: (AtmosphereTheme) -> Unit
) {
    SettingsToggleRow(
        title = stringResource(theme.titleRes()),
        subtitle = theme.whenRes()?.let { stringResource(it) },
        checked = enabled,
        onToggle = remember(theme, enabled, onSkip) { { onSkip(theme, !enabled) } },
        modifier = modifier,
        onFocused = remember(theme, onFocused) { { onFocused(theme) } }
    )
}

@Composable
private fun AtmosphereOptionRows(
    settings: AtmosphereSettings,
    viewModel: AtmosphereSettingsViewModel,
    introSound: Boolean,
    introAnimation: Boolean
) {
    AtmosphereChoiceRow(
        title = stringResource(R.string.atmosphere_amount_title),
        subtitle = stringResource(R.string.atmosphere_amount_subtitle),
        selected = settings.amount,
        options = listOf(
            AtmosphereAmount.LESS to stringResource(R.string.atmosphere_amount_less),
            AtmosphereAmount.NORMAL to stringResource(R.string.atmosphere_amount_normal),
            AtmosphereAmount.MORE to stringResource(R.string.atmosphere_amount_more)
        ),
        onSelect = viewModel::setAmount
    )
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
    AtmosphereLessFlashingRow(settings.lessFlashing, viewModel::setLessFlashing)
}

/** Test builds only: a date and time to look at any special day now. Held in memory, never saved. */
@Composable
private fun AtmospherePretendDateRow(viewModel: AtmosphereSettingsViewModel) {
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
        onToggle = { onChange(!checked) }
    )
}

@Composable
private fun AtmosphereThemeChoice(
    theme: AtmosphereTheme,
    chosen: Boolean,
    whileOff: Boolean,
    modifier: Modifier,
    onChoose: (AtmosphereTheme, Boolean) -> Unit,
    onFocused: (AtmosphereTheme) -> Unit
) {
    SettingsActionRow(
        title = stringResource(theme.titleRes()),
        subtitle = theme.whenRes()?.let { stringResource(it) },
        onClick = remember(theme, whileOff, onChoose) { { onChoose(theme, whileOff) } },
        modifier = modifier,
        onFocused = remember(theme, onFocused) { { onFocused(theme) } },
        trailingIcon = if (chosen) Icons.Filled.Check else null
    )
}

@Composable
private fun AtmosphereGroupLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = NuvioTheme.colors.TextSecondary,
        modifier = Modifier.padding(start = 14.dp, top = NuvioTheme.spacing.xs)
    )
}

@Composable
private fun <T> AtmosphereChoiceRow(
    title: String,
    subtitle: String,
    selected: T,
    options: List<Pair<T, String>>,
    value: String? = null,
    onSelect: (T) -> Unit
) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    val rowFocus = remember { FocusRequester() }
    val dismiss: () -> Unit = {
        open = false
        scope.launch {
            repeat(2) { withFrameNanos { } }
            runCatching { rowFocus.requestFocus() }
        }
    }
    SettingsActionRow(
        title = title,
        subtitle = subtitle,
        modifier = Modifier.focusRequester(rowFocus),
        value = value ?: options.firstOrNull { it.first == selected }?.second,
        onClick = { open = true }
    )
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
