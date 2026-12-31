package com.nuvio.tv.ui.screens.scout

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.scout.ScoutCountryRow
import com.nuvio.tv.core.scout.ScoutCountryShelfSource
import com.nuvio.tv.core.scout.ScoutCountryTitle
import com.nuvio.tv.core.scout.ScoutPickDetail
import com.nuvio.tv.core.scout.ScoutPicksFinder
import com.nuvio.tv.core.scout.scoutRegion
import com.nuvio.tv.core.scout.scoutCountryNextRows
import com.nuvio.tv.core.scout.scoutRegionName
import com.nuvio.tv.data.local.ScoutStore
import com.nuvio.tv.ui.components.NuvioScrollDefaults
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.inject.Inject

internal const val COUNTRY_PREFIX = "country_"
private const val COUNTRY_TILE_PREFIX = "country_tile_"
private const val COUNTRY_TAB_PREFIX = "country_tab_"
private const val COUNTRY_FOCUS_TRIES = 8
private const val COUNTRY_HERO_SETTLE_MS = 250L

data class ScoutCountryState(
    val country: String = "",
    val on: Boolean = false,
    val rows: Map<ScoutCountryRow, List<ScoutCountryTitle>> = emptyMap(),
    val tab: ScoutCountryRow = ScoutCountryRow.TOP,
    val focused: String? = null,
    val details: Map<String, ScoutPickDetail> = emptyMap(),
    val logos: Map<String, String?> = emptyMap()
) {
    val tabs: List<ScoutCountryRow> get() = ScoutCountryRow.entries.filter { rows[it].orEmpty().isNotEmpty() }
    val shownTab: ScoutCountryRow? get() = tab.takeIf { it in tabs } ?: tabs.firstOrNull()
    val titles: List<ScoutCountryTitle> get() = shownTab?.let { rows[it] }.orEmpty()
    val focusedTitle: ScoutCountryTitle? get() = titles.firstOrNull { it.pick.key == focused } ?: titles.firstOrNull()

    /** The country gets its word only when the switch is on and at least one row has enough titles. */
    val available: Boolean get() = on && country.isNotBlank() && tabs.isNotEmpty()
}

@HiltViewModel
class ScoutCountryViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val source: ScoutCountryShelfSource,
    private val finder: ScoutPicksFinder,
    private val artwork: com.nuvio.tv.core.scout.ScoutArtwork,
    private val store: ScoutStore
) : ViewModel() {
    private val _state = MutableStateFlow(ScoutCountryState(country = scoutRegion()))
    val state: StateFlow<ScoutCountryState> = _state.asStateFlow()
    private var family: Boolean? = null
    private var kids = false
    /** The rows as TMDB gave them, before the viewer's own titles and artwork. */
    private var plainRows: Map<ScoutCountryRow, List<ScoutCountryTitle>> = emptyMap()
    private var loadJob: Job? = null
    private var heroJob: Job? = null

    init {
        viewModelScope.launch {
            artwork.changes.collect {
                val plain = plainRows
                val dressed = dress(plain)
                if (plain !== plainRows) return@collect
                // The logo on screen stays until its own new one is here.
                _state.update { now -> now.copy(rows = dressed, logos = now.logos.filterKeys { it == now.focusedTitle?.pick?.key }) }
                val shown = _state.value.focusedTitle?.pick?.takeIf { it.key in _state.value.logos } ?: return@collect
                val logo = artwork.logoFor(shown) ?: finder.logo(shown)
                _state.update { it.copy(logos = it.logos + (shown.key to logo)) }
            }
        }
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(
                store.profile.map { it.settings.countryShelf }.distinctUntilChanged(),
                store.region.distinctUntilChanged()
            ) { on, country -> on to country }.collect { (on, country) ->
                _state.update {
                    if (on) {
                        it.copy(on = true, country = country)
                    } else {
                        it.copy(
                            on = false,
                            country = country,
                            rows = emptyMap(),
                            details = emptyMap(),
                            logos = emptyMap()
                        )
                    }
                }
                if (on) family?.let { load(it, country) }
            }
        }
    }

    private suspend fun dress(rows: Map<ScoutCountryRow, List<ScoutCountryTitle>>): Map<ScoutCountryRow, List<ScoutCountryTitle>> =
        rows.mapValues { (_, titles) -> artwork.forPicks(titles.map { it.pick }).zip(titles) { pick, title -> title.copy(pick = pick) } }

    /** Family night or a profile with a rating limit; the first call starts the rows. */
    fun setFamily(on: Boolean) {
        if (family == on) return
        family = on
        if (_state.value.on) load(on)
    }

    /** Coming back to the page reads the rows again, so a title watched meanwhile drops out or gets its mark. */
    fun refresh() {
        if (loadJob?.isActive == true) return
        family?.takeIf { _state.value.on }?.let(::load)
    }

    private fun load(family: Boolean, country: String = _state.value.country) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            kids = family || com.nuvio.tv.core.scout.scoutLimit(context) != null
            val result = try {
                source.shelf(country, kids)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            val rows = scoutCountryNextRows(plainRows, _state.value.country, result, country)
            if (rows === plainRows) return@launch
            plainRows = rows
            val dressed = dress(rows)
            _state.update { it.copy(country = country, rows = dressed) }
        }
    }

    fun focusTab(tab: ScoutCountryRow) {
        if (tab == _state.value.shownTab) return
        _state.update { it.copy(tab = tab, focused = null) }
        heroJob?.cancel()
        _state.value.focusedTitle?.let { title -> heroJob = viewModelScope.launch { showHero(title, kids) } }
    }

    fun focusTitle(title: ScoutCountryTitle) {
        if (_state.value.focused == title.pick.key) return
        _state.update { it.copy(focused = title.pick.key) }
        heroJob?.cancel()
        heroJob = viewModelScope.launch {
            delay(COUNTRY_HERO_SETTLE_MS)
            showHero(title, kids)
        }
    }

    private suspend fun showHero(title: ScoutCountryTitle, withRating: Boolean) {
        val key = title.pick.key
        val now = _state.value
        if (key !in now.details) finder.detail(title.pick, withRating)?.let { found -> _state.update { it.copy(details = it.details + (key to found)) } }
        if (key !in now.logos) {
            val logo = artwork.logoFor(title.pick) ?: finder.logo(title.pick)
            _state.update { it.copy(logos = it.logos + (key to logo)) }
        }
    }
}

/** The country's name as Android writes it in the app's language. */
@Composable
@ReadOnlyComposable
internal fun scoutCountryName(country: String): String =
    scoutRegionName(country, LocalConfiguration.current.locales[0])

@Composable
@ReadOnlyComposable
internal fun scoutCountryRowName(row: ScoutCountryRow, country: String): String {
    val name = scoutCountryName(country)
    return when (row) {
        ScoutCountryRow.TOP -> stringResource(R.string.scout_country_top, name)
        ScoutCountryRow.CINEMA -> stringResource(R.string.scout_country_cinemas, name)
        ScoutCountryRow.MADE -> stringResource(R.string.scout_country_made, name)
    }
}

@Composable
@ReadOnlyComposable
private fun scoutCountryDate(iso: String?, skeleton: String): String? {
    val date = iso?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
    val locale = LocalConfiguration.current.locales[0]
    return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(date)
}

/** The line under the hero: what the number, the date or the country means for this title. */
@Composable
@ReadOnlyComposable
internal fun scoutCountryWhy(row: ScoutCountryRow, title: ScoutCountryTitle, country: String): String {
    val name = scoutCountryName(country)
    return when (row) {
        ScoutCountryRow.TOP -> stringResource(R.string.scout_country_why_top, title.rank ?: 1, name)
        ScoutCountryRow.CINEMA -> scoutCountryDate(title.opened, "dMMMM")?.let { stringResource(R.string.scout_country_why_cinema, name, it) }
            ?: scoutCountryRowName(row, country)
        ScoutCountryRow.MADE -> stringResource(if (title.pick.tv) R.string.scout_country_why_made_series else R.string.scout_country_why_made_film, name)
    }
}

@Composable
@ReadOnlyComposable
private fun scoutCountryTileLine(row: ScoutCountryRow, title: ScoutCountryTitle): String? {
    if (row == ScoutCountryRow.CINEMA) scoutCountryDate(title.opened, "dMMM")?.let { return stringResource(R.string.scout_country_since, it) }
    val type = stringResource(if (title.pick.tv) R.string.type_series else R.string.type_movie)
    return listOfNotNull(type, title.pick.released?.take(4)).joinToString(" • ")
}

/** The small line above the hero's logo: what kind of list the title comes from. */
@Composable
internal fun ScoutHeroKind(label: String, icon: ImageVector) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)) {
        Icon(icon, null, tint = NuvioTheme.colors.Secondary, modifier = Modifier.size(NuvioTheme.spacing.lg))
        Text(label, style = MaterialTheme.typography.titleSmall, color = NuvioTheme.colors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The country's name, its lists as tabs, and the tiles of the list in view. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.ScoutCountryRows(
    state: ScoutCountryState,
    tileHeight: Dp,
    focus: (String) -> Modifier,
    entry: (String) -> FocusRequester,
    onTab: (ScoutCountryRow) -> Unit,
    onFocusTitle: (ScoutCountryTitle) -> Unit,
    onOpen: (ScoutCountryTitle) -> Unit,
    onLongPress: (ScoutCountryTitle) -> Unit
) {
    val shown = state.shownTab ?: return
    Row(
        modifier = Modifier.fillMaxWidth().height(ScoutLineHeight).padding(horizontal = ScoutFocusRoom),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(scoutCountryName(state.country), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = NuvioTheme.colors.TextPrimary, maxLines = 1)
    }
    val tabs = state.tabs.map { ScoutTabItem(COUNTRY_TAB_PREFIX + it.code, scoutCountryRowName(it, state.country), it == shown) }
    ScoutTabs(
        items = tabs,
        selected = entry(COUNTRY_TAB_PREFIX + shown.code),
        entry = { entry(it.key) },
        focus = focus,
        onFocused = { item -> ScoutCountryRow.entries.firstOrNull { COUNTRY_TAB_PREFIX + it.code == item.key }?.let(onTab) },
        onClick = { }
    )
    val seen = stringResource(R.string.episodes_cd_watched)
    CompositionLocalProvider(LocalBringIntoViewSpec provides NuvioScrollDefaults.smoothScrollSpec) {
        val list = key(shown) { rememberLazyListState() }
        LazyRow(
            state = list,
            modifier = Modifier.fillMaxWidth().height(tileHeight + NuvioTheme.spacing.md).scoutRowBounds()
                .then(state.titles.firstOrNull()?.let { Modifier.focusRestorer(entry(COUNTRY_TILE_PREFIX + it.pick.key)) } ?: Modifier),
            contentPadding = PaddingValues(horizontal = ScoutFocusRoom, vertical = NuvioTheme.spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xl)
        ) {
            items(state.titles, key = { it.pick.key }) { title ->
                ScoutWideTile(
                    picture = title.pick.backdrop ?: title.pick.poster,
                    title = title.pick.name,
                    line = scoutCountryTileLine(shown, title),
                    height = tileHeight,
                    onClick = { onOpen(title) },
                    onLongClick = { onLongPress(title) },
                    onFocused = { onFocusTitle(title) },
                    badge = if (title.watched) seen else null,
                    rank = title.rank,
                    modifier = focus(COUNTRY_TILE_PREFIX + title.pick.key)
                )
            }
        }
    }
}

/** Focus lands on the first tile when the page opens; coming back from a title it returns to what was pressed. */
@Composable
internal fun ScoutCountryFirstFocus(state: ScoutCountryState, last: String?, entry: (String) -> FocusRequester) {
    val first = state.titles.firstOrNull()?.pick?.key ?: return
    LaunchedEffect(Unit) {
        val back = last?.takeIf { it.startsWith(COUNTRY_PREFIX) }
        if (back != null) repeat(COUNTRY_FOCUS_TRIES) {
            if (entry(back).requestFocusAfterFrames()) return@LaunchedEffect
        }
        repeat(COUNTRY_FOCUS_TRIES) {
            if (entry(COUNTRY_TILE_PREFIX + first).requestFocusAfterFrames()) return@LaunchedEffect
        }
    }
}
