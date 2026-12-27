package com.nuvio.tv.ui.screens.detail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.core.calendar.CalendarIds
import com.nuvio.tv.core.calendar.CalendarOrigin
import com.nuvio.tv.core.calendar.CalendarTitleCandidate
import com.nuvio.tv.core.calendar.CalendarTitleType
import com.nuvio.tv.core.calendar.FilmHomeRelease
import com.nuvio.tv.core.calendar.FilmReleaseDates
import com.nuvio.tv.core.calendar.TitleReleases
import com.nuvio.tv.core.calendar.filmDatesMatter
import com.nuvio.tv.core.calendar.homeRelease
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Meta
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

@Stable
@HiltViewModel
class TitleReleaseViewModel @Inject constructor(private val releases: TitleReleases) : ViewModel() {
    fun knownDates(ids: CalendarIds): FilmReleaseDates? = releases.knownDates(ids)
    suspend fun filmDates(ids: CalendarIds): FilmReleaseDates? = releases.filmDates(ids)
    fun bellOn(type: CalendarTitleType, ids: CalendarIds): Flow<Boolean> = releases.bellOn(type, ids)
    fun setBell(title: CalendarTitleCandidate, on: Boolean) {
        viewModelScope.launch { releases.setBell(title, on) }
    }
}

/**
 * What the hero shows about a title's release. [datesLine] is null until it is known whether the title gets a line of
 * dates; [bellOn] is null when there is nothing to be reminded of.
 */
internal data class HeroRelease(
    val datesLine: Boolean? = false,
    val dates: FilmReleaseDates? = null,
    val datesRead: Boolean = false,
    val bellOn: Boolean? = null
)

/** Something is still to come: a film that is not out at home, or a series that goes on. */
internal fun titleIsAwaited(series: Boolean, status: String?, home: FilmHomeRelease?): Boolean {
    if (!series && home != null) return home != FilmHomeRelease.OUT
    return when (status?.trim()?.lowercase()) {
        "planned", "in production", "post production" -> true
        "continuing", "returning series", "current" -> series
        else -> false
    }
}

/** For the page before its details: only whether the line of dates gets its place, so the title doesn't move for it later. */
internal fun releaseBeforeDetails(title: Meta, showDates: Boolean, today: LocalDate = LocalDate.now()): HeroRelease = HeroRelease(
    datesLine = showDates && title.type == ContentType.MOVIE && !releaseIds(title).isEmpty &&
        filmDatesMatter(title.released, title.releaseInfo, today) == true
)

/** The ids release dates are asked with; a film without any never gets a line of dates. */
private fun releaseIds(meta: Meta): CalendarIds = CalendarIds.fromContentId(meta.id).merged(CalendarIds.fromContentId(meta.imdbId))

@Composable
internal fun rememberHeroRelease(viewModel: TitleReleaseViewModel?, meta: Meta, showDates: Boolean): Pair<HeroRelease, () -> Unit> {
    val series = meta.apiType.equals("series", ignoreCase = true)
    val film = meta.type == ContentType.MOVIE
    val ids = remember(meta.id, meta.imdbId) { releaseIds(meta) }
    if (viewModel == null || ids.isEmpty || (!series && !film)) return HeroRelease() to {}
    val type = if (film) CalendarTitleType.MOVIE else CalendarTitleType.SERIES
    val today = remember(meta.id) { LocalDate.now() }
    var dates by remember(meta.id) { mutableStateOf(if (film) viewModel.knownDates(ids) else null) }
    var read by remember(meta.id) { mutableStateOf(dates != null) }
    val matter = if (!film) false else filmDatesMatter(meta.released, meta.releaseInfo, today) ?: dates?.let { !it.isEmpty }
    LaunchedEffect(meta.id, ids, matter) {
        if (matter == true) {
            viewModel.filmDates(ids)?.let { dates = it }
            read = true
        }
    }
    val bell by remember(viewModel, type, ids) { viewModel.bellOn(type, ids) }.collectAsStateWithLifecycle(initialValue = false)
    var bellShown by remember(meta.id) { mutableStateOf(false) }
    val awaited = titleIsAwaited(series, meta.status, dates?.takeIf { matter == true }?.homeRelease(today))
    LaunchedEffect(meta.id, awaited, bell) { if (awaited || bell) bellShown = true }
    val release = HeroRelease(
        datesLine = if (showDates) matter else false,
        dates = dates,
        datesRead = read,
        bellOn = bell.takeIf { awaited || bell || bellShown }
    )
    return release to {
        viewModel.setBell(
            CalendarTitleCandidate(ids, type, CalendarOrigin.BELL, name = meta.name, contentId = meta.id, poster = meta.poster),
            on = !bell
        )
    }
}
