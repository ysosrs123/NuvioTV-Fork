package com.nuvio.tv.ui.screens.player

import androidx.media3.common.MimeTypes
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.ui.screens.player.audiosync.AudioSamplingMode
import com.nuvio.tv.ui.screens.player.audiosync.AudioSyncSettings
import com.nuvio.tv.ui.screens.player.autosync.AutoSyncLibassSubtitles
import com.nuvio.tv.ui.screens.player.autosync.AutoSyncPreferences
import com.nuvio.tv.ui.screens.player.autosync.AutoSyncState
import com.nuvio.tv.ui.screens.player.autosync.AutoSyncVia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AutoSyncOverride { DISABLED, AUDIO }

enum class SubtitleSyncAction { FORCE_AUDIO, USE_EMBEDDED, DISABLE, ENABLE }

data class SubtitleSyncPanelState(
    val subtitleUrl: String,
    val audioSyncAvailable: Boolean,
    val override: AutoSyncOverride?,
)

internal fun subtitleSyncActions(
    panel: SubtitleSyncPanelState,
    state: AutoSyncState?,
    via: AutoSyncVia?,
    embeddedSynced: Boolean,
): List<SubtitleSyncAction> {
    if (panel.override == AutoSyncOverride.DISABLED) return listOf(SubtitleSyncAction.ENABLE)
    return buildList {
        val embeddedResult = via == AutoSyncVia.EMBEDDED &&
            (state == AutoSyncState.SYNCED || state == AutoSyncState.PARTIAL || state == AutoSyncState.NOT_NEEDED)
        if (panel.override != AutoSyncOverride.AUDIO && panel.audioSyncAvailable && embeddedResult) {
            add(SubtitleSyncAction.FORCE_AUDIO)
        }
        if (panel.override == AutoSyncOverride.AUDIO && embeddedSynced) {
            add(SubtitleSyncAction.USE_EMBEDDED)
        }
        add(SubtitleSyncAction.DISABLE)
    }
}

internal fun PlayerRuntimeController.usesLibassAutoSync(subtitle: Subtitle): Boolean =
    !isUsingMpvEngine() &&
        (requestedUseLibassByUser || activePlayerUsesLibass) &&
        isLibassAddonSubtitle(subtitle)

internal fun PlayerRuntimeController.openSubtitleSyncPanel() {
    AutoSyncPreferences.ensureLoaded(context)
    if (!AutoSyncPreferences.isEnabled(context)) return
    val subtitle = _uiState.value.selectedAddonSubtitle ?: return
    val audioSyncAvailable = AudioSyncSettings.fallbackEnabled.value && when {
        isUsingMpvEngine() -> AudioSyncSettings.samplingMode.value != AudioSamplingMode.OFF
        usesLibassAutoSync(subtitle) -> false
        else -> canAttachAddonSubtitleViaSidecar(subtitle)
    }
    _uiState.update {
        it.copy(
            subtitleSyncPanel = SubtitleSyncPanelState(
                subtitleUrl = subtitle.url,
                audioSyncAvailable = audioSyncAvailable,
                override = autoSyncOverrides[subtitle.url],
            )
        )
    }
}

/** A sync choice closes the subtitle panel and leaves the status mark on the film. */
internal fun PlayerUiState.afterSubtitleSyncChoice(): PlayerUiState = copy(
    subtitleSyncPanel = null,
    showSubtitleOverlay = false,
    showControls = false,
    subtitleSyncMarkerUrl = selectedAddonSubtitle?.url,
)

internal fun PlayerRuntimeController.applySubtitleSyncAction(action: SubtitleSyncAction) {
    hideControlsJob?.cancel()
    _uiState.update { it.afterSubtitleSyncChoice() }
    val subtitle = _uiState.value.selectedAddonSubtitle ?: return
    when (action) {
        SubtitleSyncAction.DISABLE -> autoSyncOverrides[subtitle.url] = AutoSyncOverride.DISABLED
        SubtitleSyncAction.FORCE_AUDIO -> autoSyncOverrides[subtitle.url] = AutoSyncOverride.AUDIO
        SubtitleSyncAction.USE_EMBEDDED,
        SubtitleSyncAction.ENABLE -> autoSyncOverrides.remove(subtitle.url)
    }
    cancelAutomaticSubtitleSync()
    when {
        isUsingMpvEngine() -> {
            selectAddonSubtitle(subtitle, forceReload = true)
            runSelectedAutomaticSubtitleSync(subtitle)
        }
        usesLibassAutoSync(subtitle) -> scope.launch {
            restoreLibassOriginalSubtitle(subtitle)
            if (_uiState.value.selectedAddonSubtitle?.url == subtitle.url) {
                runSelectedAutomaticSubtitleSync(subtitle)
            }
        }
        else -> {
            if (action == SubtitleSyncAction.DISABLE) startSidecarAddonSubtitle(subtitle)
            runSelectedAutomaticSubtitleSync(subtitle)
        }
    }
}

private suspend fun PlayerRuntimeController.restoreLibassOriginalSubtitle(subtitle: Subtitle) {
    val player = _exoPlayer ?: return
    val assHandler = player.getAssHandlerCompat() ?: return
    if (PlayerSubtitleUtils.mimeTypeFromUrl(subtitle.url) != MimeTypes.TEXT_SSA) return
    val useExternalTrack = activeLibassExternalSubtitleKey != null
    val body = try {
        downloadSubtitleBody(subtitle.url, subtitle.lang, subtitle.headers)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Exception) {
        return
    }
    if (_exoPlayer !== player || _uiState.value.selectedAddonSubtitle?.url != subtitle.url) return
    val committed = AutoSyncLibassSubtitles.restoreOriginal(
        assHandler = assHandler,
        trackId = activeLibassAutoSyncTrackId ?: buildAddonSubtitleTrackId(subtitle),
        originalText = SubtitleMojibakeSanitizer.sanitize(body).toString(),
        preferExternalTrack = useExternalTrack,
        shouldCommit = {
            _exoPlayer === player &&
                _uiState.value.selectedAddonSubtitle?.url == subtitle.url &&
                (!useExternalTrack || activeLibassExternalSubtitleKey == subtitle.url)
        },
        onCommitted = {
            if (useExternalTrack) cancelLibassAddonSubtitleLoad()
        },
    )
    if (committed) {
        invalidateLibassOverlay()
        activeLibassAutoSyncTrackId = null
    }
}
