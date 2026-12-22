@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.tv.ui.screens.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.text.Cue
import androidx.media3.extractor.text.CuesWithTiming
import com.nuvio.tv.R
import com.nuvio.tv.core.aitranslate.TranslateLanguages
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.ui.screens.player.audiosync.AudioSyncTaps
import com.nuvio.tv.ui.screens.player.speechsubs.ParakeetModel
import com.nuvio.tv.ui.screens.player.speechsubs.SpeechCue
import com.nuvio.tv.ui.screens.player.speechsubs.SpeechRelease
import com.nuvio.tv.ui.screens.player.speechsubs.SpeechSubsStatus
import com.nuvio.tv.ui.screens.player.speechsubs.SpeechSubtitleEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What the subtitle panel shows for subtitles made from speech. */
data class SpeechSubtitlesUi(
    /** The film's sound is English and the player can show subtitles made from it. */
    val offered: Boolean = false,
    /** The box can't keep up: its memory or processor are too small, or a speed check failed. */
    val tooSlow: Boolean = false,
    val downloaded: Boolean = false,
    val downloading: Boolean = false,
    val progress: Float = 0f,
    val downloadFailed: Boolean = false,
    val sizeMb: Int = ParakeetModel.DOWNLOAD_MB,
    val askDownload: Boolean = false,
    val active: Boolean = false,
    val readyAheadMs: Long = 0L,
    val lowMemory: Boolean = false,
)

internal class SpeechSubtitlePlayerState {
    var engine: SpeechSubtitleEngine? = null
    var streamUrl: String? = null
    var watchJob: Job? = null
    var cuesSeen: List<SpeechCue>? = null
    var audioCheckedAtMs = 0L
    var selectAfterDownload = false
}

private const val SPEECH_URL_PREFIX = "arcspeech://"
private const val SPEECH_WATCH_MS = 1_000L

internal fun isSpeechSubtitleUrl(url: String): Boolean = url.startsWith(SPEECH_URL_PREFIX)

internal fun isSpeechSubtitle(subtitle: Subtitle): Boolean = isSpeechSubtitleUrl(subtitle.url)

private fun PlayerRuntimeController.speechSubtitle(): Subtitle = Subtitle(
    id = "arc-speech",
    url = SPEECH_URL_PREFIX + (currentVideoId ?: "video"),
    lang = "en",
    addonName = context.getString(R.string.speech_subs_row),
    addonLogo = null,
)

/** Follows the model's download state and whether the playing sound is English. */
internal fun PlayerRuntimeController.startSpeechSubtitlesWatch() {
    if (!SpeechRelease.available || speechSubs.watchJob?.isActive == true) return
    ParakeetModel.publish(context)
    speechSubs.watchJob = scope.launch {
        launch {
            ParakeetModel.state.collect { model ->
                val failed = model.error != null && model.error != "cancelled"
                _uiState.update {
                    it.copy(
                        speechSubtitles = it.speechSubtitles.copy(
                            tooSlow = model.tooSlow || !model.supported,
                            downloaded = model.downloaded,
                            downloading = model.downloading,
                            progress = model.progress,
                            downloadFailed = failed,
                        )
                    )
                }
                if (model.downloaded && speechSubs.selectAfterDownload) {
                    speechSubs.selectAfterDownload = false
                    selectSpeechSubtitles()
                }
            }
        }
        while (isActive) {
            val offered = ParakeetModel.state.value.switchedOn && !isUsingMpvEngine() && playingAudioIsEnglish()
            if (offered != _uiState.value.speechSubtitles.offered) {
                _uiState.update { it.copy(speechSubtitles = it.speechSubtitles.copy(offered = offered)) }
            }
            delay(SPEECH_WATCH_MS)
        }
    }
}

private fun PlayerRuntimeController.playingAudioFormat(): Format? {
    val player = _exoPlayer ?: return null
    for (group in player.currentTracks.groups) {
        if (group.type != C.TRACK_TYPE_AUDIO || !group.isSelected) continue
        for (i in 0 until group.length) if (group.isTrackSelected(i)) return group.getTrackFormat(i)
    }
    return null
}

/** English, or no language given (most single-track web files). */
private fun PlayerRuntimeController.playingAudioIsEnglish(): Boolean {
    val language = playingAudioFormat()?.language ?: return _exoPlayer != null
    if (language.isBlank() || language.equals("und", ignoreCase = true)) return true
    return TranslateLanguages.isEnglish(language)
}

internal fun PlayerRuntimeController.onSpeechSubtitleEvent(event: PlayerEvent.SpeechSubtitles) {
    if (!SpeechRelease.available) return
    when (event) {
        PlayerEvent.SpeechSubtitles.Select -> selectSpeechSubtitles()
        is PlayerEvent.SpeechSubtitles.Download -> {
            _uiState.update { it.copy(speechSubtitles = it.speechSubtitles.copy(askDownload = false)) }
            if (event.agreed) {
                speechSubs.selectAfterDownload = true
                ParakeetModel.startDownload(context)
            }
        }
        PlayerEvent.SpeechSubtitles.CancelDownload -> {
            speechSubs.selectAfterDownload = false
            ParakeetModel.cancel()
        }
        PlayerEvent.SpeechSubtitles.Stop -> disableSubtitles()
    }
}

private fun PlayerRuntimeController.selectSpeechSubtitles() {
    val ui = _uiState.value.speechSubtitles
    if (ui.tooSlow || !ui.offered) return
    if (!ParakeetModel.isDownloaded(context)) {
        _uiState.update { it.copy(speechSubtitles = it.speechSubtitles.copy(askDownload = true)) }
        return
    }
    val subtitle = speechSubtitle()
    onAiSubtitleManualChange(subtitle)
    selectAddonSubtitle(subtitle)
}

/** Called from the sidecar start: the speech subtitle is the attached one and its lines grow as the film plays. */
internal fun PlayerRuntimeController.startSpeechSidecar(subtitle: Subtitle): Boolean {
    sidecarSubtitleJob?.cancel()
    val generation = ++sidecarGenerationCounter
    activeSidecarGeneration = generation
    activeSidecarSubtitleKey = subtitle.url
    lastSidecarCueSignature = null
    sidecarTimedCues = emptyList()
    val engine = speechSubs.engine ?: run {
        val created = SpeechSubtitleEngine(context, speechCacheKey()) { _, status -> onSpeechStatus(status) }
        AudioSyncTaps.attachSpeech(currentStreamUrl, created)
        speechSubs.engine = created
        speechSubs.streamUrl = currentStreamUrl
        created
    }
    speechSubs.cuesSeen = null
    _uiState.update { it.copy(speechSubtitles = it.speechSubtitles.copy(active = true)) }
    postToSubtitleView { view -> view.setTag(R.id.player_view_sidecar_generation_tag, subtitle.url) }
    sidecarSubtitleJob = scope.launch {
        while (isActive && activeSidecarSubtitleKey == subtitle.url && activeSidecarGeneration == generation) {
            if (speechSubs.streamUrl != currentStreamUrl) {
                disableSubtitles()
                break
            }
            feedSpeechEngine(engine)
            renderSidecarCuesAtCurrentPosition()
            delay(SIDECAR_RENDER_INTERVAL_MS)
        }
    }
    return true
}

private fun PlayerRuntimeController.feedSpeechEngine(engine: SpeechSubtitleEngine) {
    val player = _exoPlayer ?: return
    engine.playheadMs = player.currentPosition.coerceAtLeast(0L)
    val now = android.os.SystemClock.elapsedRealtime()
    if (now - speechSubs.audioCheckedAtMs > SPEECH_WATCH_MS) {
        speechSubs.audioCheckedAtMs = now
        engine.audioFormat = playingAudioFormat()
    }
    val cues = engine.currentCues()
    if (cues !== speechSubs.cuesSeen) {
        speechSubs.cuesSeen = cues
        sidecarTimedCues = cues.map { cue ->
            CuesWithTiming(
                listOf(Cue.Builder().setText(cue.text).build()),
                cue.startMs * 1_000L,
                (cue.endMs - cue.startMs).coerceAtLeast(1L) * 1_000L,
            )
        }
        lastSidecarCueSignature = null
    }
}

private fun PlayerRuntimeController.onSpeechStatus(status: SpeechSubsStatus) {
    _uiState.update { state ->
        state.copy(
            speechSubtitles = state.speechSubtitles.copy(
                readyAheadMs = (status as? SpeechSubsStatus.Listening)?.readyAheadMs ?: state.speechSubtitles.readyAheadMs,
                lowMemory = status is SpeechSubsStatus.LowMemory,
                tooSlow = status is SpeechSubsStatus.TooSlow || state.speechSubtitles.tooSlow,
            )
        )
    }
    if (status is SpeechSubsStatus.TooSlow) {
        scope.launch {
            _uiState.update { it.copy(playerNotice = context.getString(R.string.speech_subs_too_slow_notice)) }
            playerNoticeJob?.cancel()
            playerNoticeJob = scope.launch {
                delay(5_000L)
                _uiState.update { it.copy(playerNotice = null) }
            }
            disableSubtitles()
        }
    }
}

/** Same title and same file give the same saved lines; a fresh debrid link of that file still matches. */
private fun PlayerRuntimeController.speechCacheKey(): String {
    val file = currentStreamUrl.substringBefore('?').substringAfterLast('/')
    return "${currentVideoId.orEmpty()}|$file"
}

internal fun PlayerRuntimeController.releaseSpeechSubtitles() {
    val engine = speechSubs.engine ?: return
    speechSubs.engine = null
    speechSubs.streamUrl = null
    speechSubs.cuesSeen = null
    AudioSyncTaps.detachSpeech(engine)
    engine.release()
    _uiState.update { it.copy(speechSubtitles = it.speechSubtitles.copy(active = false, readyAheadMs = 0L, lowMemory = false)) }
}
