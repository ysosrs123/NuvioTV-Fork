package com.nuvio.tv.ui.screens.player

import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.nuvio.tv.core.player.BufferMemoryKeeper
import com.nuvio.tv.core.stream.StreamPrefetchCache
import com.nuvio.tv.data.repository.CatalogRepositoryImpl
import com.nuvio.tv.ui.screens.player.audiosync.AudioSyncFallback
import com.nuvio.tv.ui.screens.player.audiosync.asr.SharedRecognizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MEMORY_TAG = "BufferMemory"
private const val MB = 1024L * 1024L

/** Each progress tick, on the main thread: small boxes paused under box pressure let go of what [PausedMemoryPlan] picks. */
@OptIn(UnstableApi::class)
internal fun PlayerRuntimeController.tendPausedMemory(player: ExoPlayer) {
    val keeper = bufferMemoryKeeper ?: return
    if (!keeper.smallBox) return
    if (player.playWhenReady) {
        if (pausedMemoryPlan.onPlaying()) AudioSyncFallback.resumeSpeechModel(this)
        return
    }
    if (teardownTiming != null || !inPlainPause()) return
    val state = player.playbackState
    if (state == Player.STATE_IDLE || state == Player.STATE_ENDED || player.playerError != null) return
    val now = SystemClock.elapsedRealtime()
    pausedMemoryPlan.onPaused(now)
    if (keeper.boxShort) pausedMemoryPlan.onBoxPressure()
    dropStalePausedLiveBuffer(player, keeper, now)
    dropStaleCachesOnce(now)
    releaseSpeechModelOnce(player, now)
}

private fun PlayerRuntimeController.inPlainPause(): Boolean {
    val ui = _uiState.value
    return PausedMemoryPlan.plainPause(
        scrubHold = scrubHoldPaused,
        scrubGliding = scrubGlideJob?.isActive == true,
        seekOverlay = ui.showSeekOverlay,
        previewSeekPending = ui.pendingPreviewSeekPosition != null,
    )
}

/** The subtitle speech model closes now instead of three minutes after the last use; play loads it again if needed. */
private fun PlayerRuntimeController.releaseSpeechModelOnce(player: ExoPlayer, now: Long) {
    if (!pausedMemoryPlan.wantsSpeechRelease(now, SharedRecognizer.isLoaded)) return
    pausedMemoryPlan.markSpeechReleased()
    val pause = pausedMemoryPlan.currentPause()
    val pausedS = pausedMemoryPlan.pausedForMs(now) / 1000
    scope.launch {
        val closed = withContext(Dispatchers.IO) {
            runCatching { AudioSyncFallback.releaseSpeechModelForMemory(this@releaseSpeechModelOnce) }.getOrDefault(false)
        }
        Log.i(MEMORY_TAG, "BUFFER_MEMORY: paused under box pressure pausedS=$pausedS, speech model " +
            if (closed) "closed" else "kept: still in use")
        // Play came while the model was closing: whatever the order, play gets it back.
        if (!pausedMemoryPlan.stillThePause(pause) || player.playWhenReady) {
            AudioSyncFallback.resumeSpeechModel(this@releaseSpeechModelOnce)
        }
    }
}

/**
 * Arc's own memory caches lose only what is already past its freshness limit, so nothing is fetched again early,
 * then one GC returns the space. The full meta cache and the translated titles stay: the player reads the first
 * while it plays, and the second has no age limit and refills with a TMDB call per title.
 */
private fun PlayerRuntimeController.dropStaleCachesOnce(now: Long) {
    if (!pausedMemoryPlan.wantsCacheDrop(now)) return
    pausedMemoryPlan.markCachesDropped()
    val pausedS = pausedMemoryPlan.pausedForMs(now) / 1000
    scope.launch(Dispatchers.Default) {
        val rows = runCatching { CatalogRepositoryImpl.dropStaleRows() }.getOrDefault(0)
        val meta = runCatching { metaRepository.dropStaleCaches() }.getOrDefault(0)
        val searches = runCatching { streamRepository.dropStaleSearches() }.getOrDefault(0)
        val prefetch = runCatching { StreamPrefetchCache.dropStale() }.getOrDefault(0)
        val runtime = Runtime.getRuntime()
        val beforeMb = (runtime.totalMemory() - runtime.freeMemory()) / MB
        runtime.gc()
        val afterMb = (runtime.totalMemory() - runtime.freeMemory()) / MB
        Log.i(MEMORY_TAG, "BUFFER_MEMORY: paused under box pressure pausedS=$pausedS, stale caches dropped rows=$rows " +
            "meta=$meta searches=$searches prefetch=$prefetch, one GC javaHeapMb=$beforeMb->$afterMb")
    }
}

@OptIn(UnstableApi::class)
private fun PlayerRuntimeController.dropStalePausedLiveBuffer(player: ExoPlayer, keeper: BufferMemoryKeeper, now: Long) {
    if (!pausedMemoryPlan.wantsLiveDrop(now, player.isCurrentMediaItemLive, player.isCurrentMediaItemDynamic) {
            player.liveWindowMs()
        }
    ) return
    pausedMemoryPlan.markLiveDropped()
    val pausedS = pausedMemoryPlan.pausedForMs(now) / 1000
    val windowS = (player.liveWindowMs() ?: 0L) / 1000
    keeper.emptyPausedBuffer {
        scope.launch {
            if (_exoPlayer !== player || player.playWhenReady || player.playbackState == Player.STATE_IDLE ||
                !inPlainPause()
            ) {
                keeper.liftEmptyPausedCap()
                return@launch
            }
            Log.i(MEMORY_TAG, "BUFFER_MEMORY: paused live stream past its window pausedS=$pausedS windowS=$windowS, " +
                "jumping to the live point")
            player.seekToDefaultPosition()
        }
    }
}

private fun Player.liveWindowMs(): Long? {
    val timeline = currentTimeline
    if (timeline.isEmpty) return null
    return timeline.getWindow(currentMediaItemIndex, Timeline.Window()).durationMs.takeIf { it != C.TIME_UNSET && it > 0L }
}
