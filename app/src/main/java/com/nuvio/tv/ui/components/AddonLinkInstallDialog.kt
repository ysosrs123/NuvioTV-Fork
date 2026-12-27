package com.nuvio.tv.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.theme.NuvioTheme

/** A stremio:// or nuvio:// link asked to install an addon. Cancel has the focus, so a stray OK installs nothing. */
@Composable
fun AddonLinkInstallDialog(
    addonName: String,
    address: String,
    onInstall: () -> Unit,
    onDismiss: () -> Unit
) {
    val cancelFocusRequester = remember { FocusRequester() }

    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.addon_install_title),
        subtitle = stringResource(R.string.addon_link_install_body, addonName, addonLinkHost(address))
    ) {
        LaunchedEffect(Unit) { cancelFocusRequester.requestFocusAfterFrames() }
        Row(
            modifier = Modifier.dialogButtons().fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            SettingsDialogActionButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(cancelFocusRequester)
            )
            SettingsDialogActionButton(
                text = stringResource(R.string.addon_install_btn),
                onClick = onInstall,
                primary = true,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/** The site the addon comes from, as the viewer would recognise it. */
internal fun addonLinkHost(address: String): String =
    runCatching { java.net.URI(address).host }.getOrNull()?.removePrefix("www.")?.takeIf { it.isNotBlank() } ?: address
