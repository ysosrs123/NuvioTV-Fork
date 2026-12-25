@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings.streamchoice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.qr.QrCodeGenerator
import com.nuvio.tv.core.server.DeviceIpAddress
import com.nuvio.tv.core.server.StreamPatternServer
import com.nuvio.tv.core.streamrules.Choice
import com.nuvio.tv.core.streamrules.GroupsAndWords
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.account.InputField
import com.nuvio.tv.ui.screens.addon.QrCodeOverlay
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionRow
import com.nuvio.tv.ui.screens.settings.SettingsPickerOption
import com.nuvio.tv.ui.screens.settings.SettingsSingleChoiceDialog
import com.nuvio.tv.ui.theme.NuvioTheme

@Composable
internal fun AddGroupDialog(groups: List<Pair<String, Int>>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    if (groups.isEmpty()) {
        MessageDialog(
            title = stringResource(R.string.formats_add_group_title),
            message = stringResource(R.string.formats_add_group_empty),
            onDismiss = onDismiss
        )
        return
    }
    val options = groups.map { (name, count) ->
        SettingsPickerOption(value = name, title = name, description = pluralStringResource(R.plurals.formats_group_seen, count, count))
    }
    SettingsSingleChoiceDialog(
        title = stringResource(R.string.formats_add_group_title),
        subtitle = stringResource(R.string.formats_add_group_dialog_sub),
        options = options,
        selectedValue = "",
        onOptionSelected = onPick,
        onDismiss = onDismiss,
        width = 520.dp,
        maxHeight = 420.dp
    )
}

@Composable
internal fun AddWordDialog(onAdd: (String) -> Unit, onDismiss: () -> Unit) {
    var typed by remember { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    val fieldFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { fieldFocus.requestFocus() } }
    val submit = {
        val word = GroupsAndWords.cleanWord(typed)
        if (word == null) invalid = true else onAdd(word)
    }
    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.formats_add_word_title),
        subtitle = stringResource(R.string.formats_add_word_dialog_sub),
        width = 560.dp,
        suppressFirstKeyUp = false
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)) {
            InputField(
                value = typed,
                onValueChange = { typed = it; invalid = false },
                placeholder = stringResource(R.string.formats_add_word_placeholder),
                onImeAction = submit,
                modifier = Modifier.fillMaxWidth().focusRequester(fieldFocus)
            )
            if (invalid) {
                Text(
                    text = stringResource(R.string.formats_add_word_invalid),
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.Warning
                )
            }
            SettingsDialogActionRow {
                SettingsDialogActionButton(text = stringResource(R.string.action_cancel), onClick = onDismiss)
                SettingsDialogActionButton(text = stringResource(R.string.formats_add_word_save), onClick = submit, primary = true)
            }
        }
    }
}

@Composable
internal fun RemoveTraitDialog(name: String, onRemove: () -> Unit, onDismiss: () -> Unit) {
    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.formats_remove_title, name),
        width = 480.dp,
        suppressFirstKeyUp = true
    ) {
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        SettingsDialogActionRow {
            SettingsDialogActionButton(text = stringResource(R.string.action_cancel), onClick = onDismiss, modifier = Modifier.focusRequester(focus))
            SettingsDialogActionButton(text = stringResource(R.string.formats_remove), onClick = onRemove, primary = true, destructive = true)
        }
    }
}

@Composable
internal fun MessageDialog(title: String, message: String, onDismiss: () -> Unit) {
    NuvioDialog(onDismiss = onDismiss, title = title, subtitle = message, width = 520.dp, suppressFirstKeyUp = false) {
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        SettingsDialogActionRow {
            SettingsDialogActionButton(text = stringResource(R.string.formats_ok), onClick = onDismiss, primary = true, modifier = Modifier.focusRequester(focus))
        }
    }
}

/** Expert patterns are edited on the phone: the TV serves a small page and shows its address as a QR code. */
@Composable
internal fun ExpertPatternsDialog(patterns: Map<String, Choice>, onChange: (Map<String, Choice>) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val latest by rememberUpdatedState(patterns)
    val save by rememberUpdatedState(onChange)
    var page by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var failed by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val ip = DeviceIpAddress.get(context)
        val server = ip?.let {
            StreamPatternServer.startOnAvailablePort(current = { latest }, onChange = { save(it) }, context = context)
        }
        if (server == null) failed = true else "http://$ip:${server.listeningPort}".let { page = Triple(it, server.qrLink(it), server.code) }
        onDispose { server?.stop() }
    }
    if (failed) {
        MessageDialog(
            title = stringResource(R.string.formats_expert),
            message = stringResource(R.string.error_network_required),
            onDismiss = onDismiss
        )
        return
    }
    val (address, link, code) = page ?: return
    val bitmap = remember(link) { runCatching { QrCodeGenerator.generate(link, 512) }.getOrNull() }
    QrCodeOverlay(
        qrBitmap = bitmap,
        serverUrl = address,
        code = code,
        instruction = stringResource(R.string.formats_expert_qr),
        onClose = onDismiss
    )
}
