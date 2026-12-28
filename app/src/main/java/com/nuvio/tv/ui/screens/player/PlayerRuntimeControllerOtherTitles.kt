package com.nuvio.tv.ui.screens.player

import android.widget.Toast
import com.nuvio.tv.core.streamrules.FileTitles
import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The search for another source found only files of another film or show: the list opens once the error is there. */
internal fun PlayerRuntimeController.noteOtherTitlesLeft(untried: (Stream) -> Boolean) {
    val titles = streamRulesFor(currentVideoId, currentSeason, currentEpisode).titles
    val left = FileTitles.another(_uiState.value.sourceAllStreams, titles).keys.any(untried)
    otherTitlesLeftUrl = currentStreamUrl.takeIf { left }
}

internal fun PlayerRuntimeController.observeOtherTitlesLeft() {
    scope.launch {
        _uiState.map { it.error }.distinctUntilChanged().collect { error ->
            if (error == null || otherTitlesLeftUrl == null) return@collect
            val url = otherTitlesLeftUrl
            otherTitlesLeftUrl = null
            if (url != currentStreamUrl || _uiState.value.certificateQuestion != null) return@collect
            openSourcesOverError(error)
        }
    }
}

/** The viewer chooses from the list, where the row says what the file is. The error comes back when they leave it. */
private fun PlayerRuntimeController.openSourcesOverError(error: String) {
    cancelStartupWatchdog()
    _uiState.update { it.withErrorHeldBehindSources() }
    com.nuvio.tv.ui.components.ArcNotice.makeText(context, error, Toast.LENGTH_LONG).show()
    showSourcesPanel()
}

internal fun PlayerUiState.withErrorHeldBehindSources(): PlayerUiState {
    val card = errorCard.matching(error)
    return copy(error = null, errorCard = null, errorCardBeforeSources = card, errorBeforeSources = error.takeIf { card == null })
}

internal val PlayerUiState.errorWaitsBehindSources: Boolean get() = errorCardBeforeSources != null || errorBeforeSources != null
