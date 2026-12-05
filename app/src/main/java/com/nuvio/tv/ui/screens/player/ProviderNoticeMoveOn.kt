package com.nuvio.tv.ui.screens.player

import android.util.Log
import kotlinx.coroutines.flow.update

/**
 * A source auto play chose that still sends the add-on's short notice clip (after the re-ask, see
 * [NOTICE_REASK_DELAY_MS]) is left for the next source instead of stopping on the notice card. A source the viewer
 * picked keeps the card, so they can stay on it, and media server playback keeps its own fallback.
 */
internal object ProviderNoticeMoveOn {
    fun chosenByArc(failoversSoFar: Int, currentUrl: String, autoSelectedUrl: String?): Boolean =
        failoversSoFar > 0 || (currentUrl.isNotBlank() && currentUrl == autoSelectedUrl)

    fun applies(chosenByArc: Boolean, mediaServerPlayback: Boolean): Boolean = chosenByArc && !mediaServerPlayback
}

/**
 * False when the rule does not apply or no other source could be started: the caller shows the card. The next source
 * starts where the viewer's saved progress says, never at the notice clip's position. The notice card is held, so it
 * is the one shown if the search finds nothing.
 */
internal fun PlayerRuntimeController.movedOnAfterProviderNotice(notice: PlayerErrorCard): Boolean {
    val chosenByArc = ProviderNoticeMoveOn.chosenByArc(deadSourceFailoverCount, currentStreamUrl, autoSelectedSourceUrl)
    if (!ProviderNoticeMoveOn.applies(chosenByArc, serverPlayback.session(currentStreamUrl) != null)) return false
    val line = "PLACEHOLDER_MOVE_ON host=${currentStreamUrl.safeHost()} failovers=$deadSourceFailoverCount"
    Log.w(PlayerRuntimeController.TAG, line)
    playbackAnalyticsDiagnostics.recordRawEventLine(line)
    holdFailoverCard(notice, notice.message)
    _uiState.update { it.copy(pendingSeekPosition = null) }
    return advanceToNextLiveSource(notice.message, carryPosition = false).also { moved ->
        if (!moved) heldFailoverCard = null
    }
}
