package com.nuvio.tv.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.player.SpeechDownloadDialog
import com.nuvio.tv.ui.screens.player.speechsubs.ParakeetModel
import com.nuvio.tv.ui.screens.player.speechsubs.SpeechRelease

/** Download, cancel or delete the speech model; boxes that can't run it see why. */
@Composable
internal fun speechSubtitleSettingsItems(enabled: Boolean) {
    if (!SpeechRelease.available) return
    val context = LocalContext.current
    LaunchedEffect(Unit) { ParakeetModel.publish(context) }
    val model by ParakeetModel.state.collectAsState()
    var askDownload by remember { mutableStateOf(false) }
    var askDelete by remember { mutableStateOf(false) }
    val usable = model.supported && !model.tooSlow
    SettingsToggleRow(
        title = stringResource(R.string.speech_subs_settings_title),
        subtitle = stringResource(R.string.speech_subs_switch_sub),
        checked = model.switchedOn,
        onToggle = { ParakeetModel.setSwitchedOn(context, !model.switchedOn) },
        enabled = enabled,
        expandSubtitleOnFocus = true,
    )
    if (!model.switchedOn && !model.downloaded) return
    SettingsActionRow(
        title = stringResource(R.string.speech_subs_model_title),
        subtitle = stringResource(R.string.speech_subs_settings_sub),
        value = when {
            !usable -> stringResource(R.string.speech_subs_too_slow)
            model.downloading -> stringResource(R.string.speech_subs_settings_downloading, (model.progress * 100).toInt())
            model.downloaded -> stringResource(R.string.speech_subs_settings_downloaded, model.sizeMb)
            else -> stringResource(R.string.speech_subs_settings_absent)
        },
        enabled = enabled && ((usable && model.switchedOn) || model.downloaded),
        onClick = {
            when {
                model.downloading -> ParakeetModel.cancel()
                model.downloaded -> askDelete = true
                usable && model.switchedOn -> askDownload = true
            }
        }
    )
    if (askDownload) {
        SpeechDownloadDialog(
            sizeMb = model.sizeMb,
            onDownload = {
                askDownload = false
                ParakeetModel.startDownload(context)
            },
            onDecline = { askDownload = false }
        )
    }
    if (askDelete) {
        NuvioDialog(
            onDismiss = { askDelete = false },
            title = stringResource(R.string.speech_subs_delete_title),
            subtitle = stringResource(R.string.speech_subs_delete_body, model.sizeMb),
            width = 520.dp,
            solidWithoutBlur = true
        ) {
            SettingsDialogActionRow {
                SettingsDialogActionButton(
                    text = stringResource(R.string.speech_subs_delete),
                    onClick = {
                        askDelete = false
                        ParakeetModel.delete(context)
                    },
                    primary = true
                )
                SettingsDialogActionButton(text = stringResource(R.string.speech_subs_keep), onClick = { askDelete = false })
            }
        }
    }
}
