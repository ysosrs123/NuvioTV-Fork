@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.account

import com.nuvio.tv.ui.v2.components.arcLook
import com.nuvio.tv.ui.v2.components.ArcLook
import com.nuvio.tv.ui.theme.NuvioPrimitives
import androidx.tv.material3.Text
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Button
import androidx.compose.ui.graphics.Color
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
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.theme.NuvioTheme

@Composable
internal fun AccountSignOutConfirmationDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val cancelFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        cancelFocusRequester.requestFocus()
    }

    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.account_sign_out_confirm_title),
        subtitle = stringResource(R.string.account_sign_out_confirm_subtitle),
        suppressFirstKeyUp = false
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
        ) {
            SignOutDialogButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(cancelFocusRequester)
            )
            SignOutDialogButton(
                text = stringResource(R.string.account_sign_out),
                onClick = onConfirm,
                destructive = true,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/** The Standard Look keeps its card and red button, the other looks take the shared pop-up button. */
@Composable
private fun SignOutDialogButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    destructive: Boolean = false
) {
    if (arcLook() != ArcLook.STANDARD) {
        SettingsDialogActionButton(text = text, onClick = onClick, destructive = destructive, modifier = modifier)
        return
    }
    val rest = if (destructive) NuvioPrimitives.red600.copy(alpha = 0.25f) else NuvioTheme.colors.BackgroundCard
    val ink = if (destructive) Color(0xFFF44336) else NuvioTheme.colors.TextPrimary
    Button(
        onClick = onClick,
        modifier = modifier,
        colors = ButtonDefaults.colors(containerColor = rest, contentColor = ink)
    ) {
        Text(text)
    }
}
