package com.nuvio.tv.livetv.sports

import com.nuvio.tv.core.player.PlayerSessionTracker
import com.nuvio.tv.livetv.player.LivePlaybackState
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import com.nuvio.tv.core.network.consumeCancellableResponse
import okhttp3.Call
import okhttp3.Response

internal fun sportsCatalogueAllowed(background: Flow<Boolean>, viewers: Flow<Int>): Flow<Boolean> =
    combine(background, viewers) { idle, count -> idle || count > 0 }.distinctUntilChanged()

/** Only an optional 15-minute timer tick may be skipped, and only once per pass. */
internal fun periodicMatchDue(
    elapsedMs: Long,
    visible: Boolean,
    hasMatches: Boolean,
    hasReminders: Boolean,
    busy: Boolean
): Boolean {
    if (elapsedMs <= 10 * 60_000L) return false
    return visible || !hasMatches || hasReminders || !busy || elapsedMs > 25 * 60_000L
}

/** A large guide can take a full timer period to scan. Measure the break from completion,
 * not from the previous timer tick. Opening TV Now can request fresh listings sooner. */
internal class SportsGuideCadence {
    private var finishedAt: Long? = null
    private var lastScanOnTvNow = false

    fun due(now: Long, preview: Boolean, tvNow: Boolean): Boolean {
        val last = finishedAt ?: return true
        if (!preview || (tvNow && !lastScanOnTvNow)) return true
        return now - last >= if (tvNow) 30_000L else 300_000L
    }

    fun completed(now: Long, tvNow: Boolean) {
        finishedAt = now
        lastScanOnTvNow = tvNow
    }
}

/** Per bulk scan. Called on the matching worker between batches, including during guide discovery. */
internal class SportsMatchPacing(
    private val nanoTime: () -> Long = System::nanoTime,
    private val sleep: (Long) -> Unit = Thread::sleep
) {
    private var sliceStart = nanoTime()

    fun checkpoint(throttled: Boolean) {
        // Leave a frame's worth of time between short batches while the UI needs it.
        if (throttled && nanoTime() - sliceStart >= 4_000_000L) {
            sleep(16L)
            sliceStart = nanoTime()
        }
    }
}

/** Targeted page requests may run while browsing with a stable preview. */
internal fun sportsBrowsingAllowed(
    foreground: Flow<Boolean>,
    viewing: Flow<Int>,
    playback: Flow<LivePlaybackState>,
    fullscreen: Flow<Boolean>,
    nuvioPlaying: Flow<Boolean> = PlayerSessionTracker.isSessionOpen
): Flow<Boolean> = combine(foreground, viewing, playback, fullscreen, nuvioPlaying) { front, viewers, live, full, vod ->
    front && !vod && !full && !live.isBuffering &&
        (live.channelKey == null || viewers > 0)
}.distinctUntilChanged()

/** An opened game's local channel/EPG lookup must work even when its preview is stalled. */
internal fun sportsChannelLookupAllowed(
    foreground: Flow<Boolean>,
    viewing: Flow<Int>,
    fullscreen: Flow<Boolean>,
    nuvioPlaying: Flow<Boolean> = PlayerSessionTracker.isSessionOpen
): Flow<Boolean> = combine(foreground, viewing, fullscreen, nuvioPlaying) { front, viewers, full, vod ->
    front && viewers > 0 && !full && !vod
}.distinctUntilChanged()

/** Bulk catalogue downloads and whole-guide scans also yield to the Sports preview player. */
internal fun sportsBackgroundAllowed(
    foreground: Flow<Boolean>,
    playback: Flow<LivePlaybackState>,
    fullscreen: Flow<Boolean>,
    nuvioPlaying: Flow<Boolean> = PlayerSessionTracker.bulkPlaybackActive
): Flow<Boolean> = combine(foreground, playback, fullscreen, nuvioPlaying) { front, live, full, vod ->
    front && !vod && !full && live.channelKey == null && !live.isBuffering
}.distinctUntilChanged()

/** Keep the hold across a trailer-to-player handoff. Only offscreen work waits out preview gaps. */
@OptIn(FlowPreview::class)
internal fun sportsBulkMatchingAllowed(
    viewers: Flow<Int>,
    playbackActive: Flow<Boolean> = PlayerSessionTracker.playbackActive
): Flow<Boolean> = combine(viewers, playbackActive) { count, playing -> playing to (count > 0) }
    .distinctUntilChanged()
    .debounce { (playing, visible) -> if (playing || visible) 0L else 5_000L }
    .map { (playing, _) -> !playing }
    .distinctUntilChanged()

/** Retry an interrupted matching pass once playback lets it run again. */
@OptIn(ExperimentalCoroutinesApi::class)
internal suspend fun Flow<Boolean>.matchWhenAllowed(match: suspend () -> Unit) {
    mapLatest { allowed ->
        if (allowed) {
            try {
                match()
            } catch (cancelled: CancellationException) {
                // A guide revision can invalidate just this pass. Let the next trigger through.
                // If playback or the parent cancelled this coroutine, discard this attempt.
                currentCoroutineContext().ensureActive()
            }
        }
        allowed
    }.first { it }
}

/** Parallel catch-up is for an idle Sports screen. A trailer also keeps the slower playback cadence. */
internal fun sportsScoreCatchUpAllowed(idle: Flow<Boolean>, browsing: Flow<Boolean>,
    playerActive: Flow<Boolean> = PlayerSessionTracker.playbackActive): Flow<Boolean> =
    combine(idle, browsing, playerActive) { available, visible, playing -> available && visible && !playing }
        .distinctUntilChanged()

/** Only the small watched-game score requests may continue once playback is stable. */
internal fun sportsScoresAllowed(
    foreground: Flow<Boolean>,
    playback: Flow<LivePlaybackState>,
    nuvioPlaying: Flow<Boolean> = PlayerSessionTracker.isSessionOpen,
    viewing: Flow<Int> = flowOf(0)
): Flow<Boolean> = combine(foreground, playback, nuvioPlaying, viewing) { front, live, vod, viewers ->
    front && !vod && !live.isBuffering && (live.channelKey == null || live.isPlaying || viewers > 0)
}.distinctUntilChanged()

/** Finished games need their original guide entries immediately, without a five-hour wait. */
internal fun sportsReplayLookup(event: SportsEvent, now: Long): Boolean =
    event.state != GameState.LIVE && !event.isPausedOngoingCricket(now) &&
        (event.endMs == null || event.endMs <= now) &&
        (event.state == GameState.POST || event.endMs?.let { it <= now } == true)

/** One page request or refinement, with no observer left behind after it finishes. */
internal suspend fun StateFlow<Boolean>.whileAllowed(block: suspend () -> Unit) = coroutineScope {
    if (!value) return@coroutineScope
    val work = async { block() }
    val guard = launch(start = CoroutineStart.UNDISPATCHED) {
        first { !it }
        work.cancel()
    }
    try { work.await() } finally { guard.cancel() }
}

/** Cache fallback and retry paths must never turn cancellation into another request. */
internal suspend inline fun <T> sportsCatching(block: () -> T): Result<T> {
    currentCoroutineContext().ensureActive()
    return try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        currentCoroutineContext().ensureActive()
        Result.failure(error)
    }
}

/** Keep cancellation connected to the socket until the response body has been consumed. */
internal suspend fun <T> Call.consumeSportsResponse(consume: (Response) -> T): T =
    consumeCancellableResponse(consume)

/** Pacing must never park a guide/import worker or an opened game's lookup. */
internal object SportsWork {
    private fun worker(name: String) = java.util.concurrent.Executors.newSingleThreadExecutor { task ->
        Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND - 1); task.run() },
            name).apply { isDaemon = true }
    }.asCoroutineDispatcher()

    val bulk by lazy { worker("nuvio-sports-bulk") }
    val current by lazy { worker("nuvio-sports-current") }
}
