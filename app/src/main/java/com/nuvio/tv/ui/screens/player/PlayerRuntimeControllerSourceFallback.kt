package com.nuvio.tv.ui.screens.player

import android.util.Log
import com.nuvio.tv.R
import com.nuvio.tv.core.debrid.DirectDebridPlayableResult
import com.nuvio.tv.core.player.BusyHosts
import com.nuvio.tv.core.streamrules.AutoPlayRules
import com.nuvio.tv.core.streamrules.PickContext
import com.nuvio.tv.core.streamrules.Purpose
import com.nuvio.tv.core.streamrules.StreamChoice
import com.nuvio.tv.core.streamrules.StreamRules
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.domain.model.DebridStreamPreferences
import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SOURCE_FALLBACK_POLL_COUNT = 30
private const val SOURCE_FALLBACK_POLL_INTERVAL_MS = 500L

/**
 * Treats a source that shows no first frame within the configured start-up time as failed, so it
 * falls back to the next matching source. It has an effect only where that fallback applies. It
 * runs for both engines; the mpv startup watchdog keeps its own limits, so whichever fires first
 * starts the fallback.
 */
internal fun PlayerRuntimeController.scheduleSourceStartupTimeout() {
    sourceStartupTimeoutJob?.cancel()
    val url = currentStreamUrl
    sourceStartupTimeoutJob = scope.launch {
        val timeoutSeconds = streamAutoPlayFallbackStartupTimeoutSeconds
        delay(timeoutSeconds * 1_000L)
        if (hasRenderedFirstFrame || currentStreamUrl != url) return@launch
        if (_uiState.value.error != null || isInBackground) return@launch
        // The last source allowed keeps loading, as it would without the fallback.
        if (sourceFallbackAttempts >= streamAutoPlayFallbackMaxSources) return@launch
        val message = context.getString(R.string.player_error_source_startup_timeout, timeoutSeconds)
        if (tryFallbackToNextSourceAfterError(message)) {
            Log.w(PlayerRuntimeController.TAG, "Source showed no first frame in ${timeoutSeconds}s, falling back")
        }
    }
}

/** Shows [errorMessage] as the playback error unless the next matching source is tried instead. */
internal fun PlayerRuntimeController.showErrorUnlessSourceFallback(errorMessage: String) {
    if (tryFallbackToNextSourceAfterError(errorMessage)) return
    _uiState.update {
        it.copy(
            error = errorMessage,
            isBuffering = false,
            showLoadingOverlay = false,
            showPauseOverlay = false
        )
    }
}

/**
 * When the auto-selected source fails before playback starts, quietly plays the next source that
 * auto source selection would pick, up to the configured number of further sources. It never
 * applies to a source the user picked, and it excludes the engine switch on error.
 *
 * Returns `true` when a fallback was started and the error must not be shown yet.
 */
internal fun PlayerRuntimeController.tryFallbackToNextSourceAfterError(errorMessage: String): Boolean {
    if (sourceFallbackJob?.isActive == true) return true
    BusyHosts.app.onSourceLeft()
    if (!streamAutoPlayFallbackActive || autoSwitchInternalPlayerOnErrorEnabled) return false
    if (hasRenderedFirstFrame && !tunneledFirstFrameAssumed) return false
    val failedUrl = currentStreamUrl
    if (failedUrl.isBlank() || failedUrl != autoSelectedSourceUrl) return false
    if (sourceFallbackAttempts >= streamAutoPlayFallbackMaxSources) {
        // The last source tried was saved for reuse when it started playing, but it failed.
        streamCacheKey?.let { key -> scope.launch { streamLinkCacheDataStore.remove(key) } }
        return false
    }
    val videoId = currentVideoId ?: contentId ?: return false

    val state = _uiState.value
    val failedAddonName = currentAddonName
    val failedInfoHash = state.currentStreamInfoHash ?: navigationArgs.infoHash
    sourceFallbackTriedKeys += "url:$failedUrl"
    val season = currentSeason
    val episode = currentEpisode

    sourceFallbackJob = scope.launch {
        showRecoveryOverlay()
        // Joins the shared source search, so results the stream screen already found are reused.
        loadSourceStreams(forceRefresh = false)
        val settings = playerSettingsDataStore.playerSettings.first()
        val installedAddonNames = streamAddonsFor(videoId).map { it.displayName }.toSet()
        val debridPreferences = runCatching { debridSettingsDataStore.settings.first().streamPreferences }.getOrNull()
        val compiledRules = streamRulesFor(videoId, season, episode)

        var polls = 0
        var nothingLeft = false
        while (sourceFallbackAttempts < streamAutoPlayFallbackMaxSources) {
            val sources = _uiState.value
            val tried = sourceFallbackTriedKeys.toSet()
            val next = withContext(Dispatchers.Default) {
                nextSourceFallbackCandidate(
                    streams = sources.sourceAllStreams,
                    settings = settings,
                    installedAddonNames = installedAddonNames,
                    triedKeys = tried,
                    failedAddonName = failedAddonName,
                    failedInfoHash = failedInfoHash,
                    runtimeMs = rankingRuntimeMs(),
                    debridStreamPreferences = debridPreferences,
                    rules = compiledRules,
                    originalLanguage = contentLanguage,
                    anime = animeTitle(),
                    airingSeason = airingSeason()
                )
            }
            if (next == null) {
                val searchDone = !sources.isLoadingSourceStreams &&
                    (sources.sourceAllStreams.isNotEmpty() || sources.sourceStreamsError != null)
                nothingLeft = searchDone
                if (searchDone || polls >= SOURCE_FALLBACK_POLL_COUNT) break
                delay(SOURCE_FALLBACK_POLL_INTERVAL_MS)
                polls++
                continue
            }
            sourceFallbackTriedKeys += next.sourceFallbackKey()
            sourceFallbackAttempts++

            val playable = (directDebridResolver.resolveToPlayableStream(next, season, episode)
                as? DirectDebridPlayableResult.Success)?.stream
            val url = playable?.getStreamUrl()
            if (playable == null || url.isNullOrBlank() || url == failedUrl) {
                Log.d(PlayerRuntimeController.TAG, "Fallback source from ${next.addonName} has no playable link, trying the next one")
                continue
            }
            Log.i(
                PlayerRuntimeController.TAG,
                "Source failed to start, falling back to ${playable.name ?: playable.addonName} from ${playable.addonName}"
            )
            val startedByItself = currentEpisodeAutoPlayed
            val refusedFirst = certificateRefusedFirst
            switchToSourceStream(playable)
            currentEpisodeAutoPlayed = startedByItself
            certificateRefusedFirst = refusedFirst
            autoSelectedSourceUrl = currentStreamUrl
            sourceFallbackTriedKeys += "url:$currentStreamUrl"
            return@launch
        }

        // The last source that failed may have been saved for reuse.
        streamCacheKey?.let { streamLinkCacheDataStore.remove(it) }
        if (nothingLeft) noteOtherTitlesLeft { it.sourceFallbackKey() !in sourceFallbackTriedKeys }
        _uiState.update {
            it.copy(
                error = errorMessage,
                isBuffering = false,
                showLoadingOverlay = false,
                showPauseOverlay = false
            ).withCertificateQuestion(certificateQuestionAtEnd())
        }
    }
    return true
}

/**
 * The best stream auto source selection would pick from [streams], leaving out the sources
 * already tried and other copies of the torrent that failed.
 */
internal fun nextSourceFallbackCandidate(
    streams: List<Stream>,
    settings: PlayerSettings,
    installedAddonNames: Set<String>,
    triedKeys: Set<String>,
    failedAddonName: String?,
    failedInfoHash: String?,
    runtimeMs: Long?,
    debridStreamPreferences: DebridStreamPreferences? = null,
    rules: StreamRules? = null,
    originalLanguage: String? = null,
    anime: Boolean = false,
    airingSeason: Int? = null
): Stream? {
    // Judged over the whole list: the right file may be the one that failed.
    val untried = com.nuvio.tv.core.streamrules.FileTitles.right(streams, rules?.titles).filterNot { stream ->
        stream.sourceFallbackKey() in triedKeys ||
            (failedInfoHash != null && stream.addonName == failedAddonName &&
                stream.getEffectiveInfoHash().equals(failedInfoHash, ignoreCase = true))
    }
    return StreamChoice.choose(
        streams = untried,
        rules = com.nuvio.tv.core.player.AutoPlaySelection.rulesFor(
            AutoPlayRules.from(settings, installedAddonNames), debridStreamPreferences, rules
        ),
        purpose = Purpose.FALLBACK,
        context = PickContext(busy = BusyHosts.app.busyIn(untried)),
        runtimeMs = runtimeMs,
        originalLanguage = originalLanguage,
        anime = anime,
        airingSeason = airingSeason
    )
}

/** Identifies a source across fresh, prepared and resolved copies of the same stream. */
/** A next episode auto play started counts as Arc's pick, like the first one; a hand-picked episode does not. */
internal fun autoSelectedUrlAfterEpisodeSwitch(isAutoPlay: Boolean, playbackUrl: String): String? =
    playbackUrl.takeIf { isAutoPlay && it.isNotBlank() && !it.startsWith("torrent://") }

internal fun Stream.sourceFallbackKey(): String =
    getEffectiveInfoHash()?.lowercase()?.let { hash -> "torrent:$addonName:$hash:${getEffectiveFileIdx() ?: -1}" }
        ?: getStreamUrl()?.let { url -> "url:$url" }
        ?: "meta:$addonName:${name.orEmpty()}:${description.orEmpty()}"
