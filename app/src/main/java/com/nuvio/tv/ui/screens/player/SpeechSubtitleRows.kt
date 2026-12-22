@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.PlayerPanelRow
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionRow

/** "From speech (English)": subtitles the box makes from the film's sound. */
@Composable
internal fun SpeechSubtitleRow(ui: SpeechSubtitlesUi, onEvent: (PlayerEvent) -> Unit) {
    val subtitle = when {
        ui.tooSlow -> stringResource(R.string.speech_subs_too_slow)
        ui.downloading -> stringResource(R.string.speech_subs_downloading, (ui.progress * 100).toInt(), ui.sizeMb)
        ui.downloadFailed && !ui.downloaded -> stringResource(R.string.speech_subs_download_failed)
        ui.active && ui.lowMemory -> stringResource(R.string.speech_subs_low_memory)
        ui.active && ui.readyAheadMs >= 60_000L ->
            stringResource(R.string.speech_subs_listening_ready, (ui.readyAheadMs / 60_000L).toInt())
        ui.active -> stringResource(R.string.speech_subs_listening)
        else -> stringResource(R.string.speech_subs_offer)
    }
    PlayerPanelRow(
        title = stringResource(R.string.speech_subs_row),
        titleEnd = stringResource(R.string.ai_subs_badge),
        subtitle = subtitle,
        selected = ui.active,
        onClick = {
            when {
                ui.tooSlow -> Unit
                ui.downloading -> onEvent(PlayerEvent.SpeechSubtitles.CancelDownload)
                ui.active -> onEvent(PlayerEvent.SpeechSubtitles.Stop)
                else -> onEvent(PlayerEvent.SpeechSubtitles.Select)
            }
        }
    )
}

/** First use: what happens, that nothing leaves the box, and the size of the one-off download. */
@Composable
internal fun SpeechDownloadDialog(sizeMb: Int, onDownload: () -> Unit, onDecline: () -> Unit) {
    val download = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { download.requestFocus() }
    }
    NuvioDialog(
        onDismiss = onDecline,
        title = stringResource(R.string.speech_subs_dialog_title),
        subtitle = stringResource(R.string.speech_subs_dialog_body, sizeMb),
        width = 560.dp,
        solidWithoutBlur = true
    ) {
        SettingsDialogActionRow {
            SettingsDialogActionButton(
                text = stringResource(R.string.speech_subs_download),
                onClick = onDownload,
                primary = true,
                modifier = Modifier.focusRequester(download)
            )
            SettingsDialogActionButton(text = stringResource(R.string.ai_subs_not_now), onClick = onDecline)
        }
    }
}
