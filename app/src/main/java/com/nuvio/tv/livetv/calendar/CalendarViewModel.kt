package com.nuvio.tv.livetv.calendar

import androidx.lifecycle.ViewModel
import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.livetv.data.BackgroundWork
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext
import java.time.ZoneId
import javax.inject.Inject

internal enum class CalendarStatus { OPENING, READY, UPDATING, PLAYBACK, RETRY }
internal data class CalendarDisplay(val items: List<CalendarItem> = emptyList(), val status: CalendarStatus = CalendarStatus.OPENING)

@HiltViewModel
internal class CalendarViewModel @Inject constructor(
    private val repository: CalendarRepository, private val labels: dagger.Lazy<CalendarEpisodeLabels>,
    private val layout: com.nuvio.tv.data.local.LayoutPreferenceDataStore,
    private val watching: dagger.Lazy<com.nuvio.tv.data.cw.ContinueWatchingRepository>,
    private val settings: com.nuvio.tv.data.local.TraktSettingsDataStore,
    val preferences: CalendarPreferences
) : ViewModel() {
    val profile = repository.profile
    private val refresh = MutableSharedFlow<Boolean>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val playing = combine(PlayerSessionTracker.playbackActive, PlayerSessionTracker.livePlayback) { video, live -> video || live }
    fun followedSports(profile: Int) = flow { emitAll(repository.followedSports(profile)) }.flowOn(BackgroundWork.quiet)
    fun refresh() { refresh.tryEmit(true) }
    fun selectFixture(item: CalendarItem) = repository.selectFixture(item)

    suspend fun labelDay(profile: Int, rows: List<CalendarItem>) =
        if (rows.none { it.kind == CalendarKind.EPISODE }) rows
        else withContext(BackgroundWork.quiet) { labels.get().apply(profile, rows) }

    fun cachedReleases(profile: Int, region: String, zone: ZoneId, window: CalendarWindow) =
        repository.cachedReleases(profile, region, zone, window)?.let {
            CalendarDisplay(it.items, if (it.retryAt > 0) CalendarStatus.RETRY else CalendarStatus.READY)
        } ?: CalendarDisplay()

    private fun episodeHistory(profile: Int) = combine(watching.get().projection,
        watching.get().settledProgress.filter { it.lease.profileId == profile }
            .map<com.nuvio.tv.data.cw.ContinueWatchingRepository.SettledProgress, Pair<String, CalendarWatchedEpisodes>?> {
                it.lease.source to CalendarWatchedEpisodes(it.watched)
            }.onStart { emit(null) },
        settings.resolvedWatchProgressSource(profile)
    ) { projection, watched, source ->
        projection?.takeIf { it.profileId == profile && it.source == source.name } to
            watched?.takeIf { it.first == source.name }?.second
    }

    fun releases(profile: Int, region: String, zone: ZoneId, window: CalendarWindow) =
        combine(repository.pages(profile, region, zone, window.first, playing, refresh, window.days),
            layout.useEpisodeThumbnailsInCw, layout.blurContinueWatchingNextUp,
            episodeHistory(profile)
        ) { page, thumbnails, blur, history ->
            if (!thumbnails) page else page.copy(items = page.items.map { it.withEpisodeArt(history.first, blur, history.second) })
        }.flowOn(BackgroundWork.quiet)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun sports(profile: Int, zone: ZoneId, window: CalendarWindow, selected: StateFlow<Long>, overview: Boolean, allSports: Boolean): Flow<CalendarDisplay> =
        playing.distinctUntilChanged().flatMapLatest { busy ->
            if (busy) flowOf(CalendarDisplay(status = CalendarStatus.PLAYBACK))
            else refresh.onStart { emit(false) }.flatMapLatest { force ->
                repository.sports(profile, zone, window, selected, force, overview, allSports).catch { e ->
                    if (e is CancellationException) throw e
                    emit(CalendarDisplay(status = CalendarStatus.RETRY))
                }
            }
        }.flowOn(BackgroundWork.quiet)
}
