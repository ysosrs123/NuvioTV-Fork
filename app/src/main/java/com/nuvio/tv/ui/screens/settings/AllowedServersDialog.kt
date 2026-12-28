package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GppMaybe
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.core.network.AllowedStreamCertificate
import com.nuvio.tv.core.network.AllowedStreamCertificates
import com.nuvio.tv.core.network.CertificateProblem
import com.nuvio.tv.core.network.StreamTrust
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.SourcePinGuard
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

/**
 * Shown while there is a server to forget. [neighbour] takes the focus when the last one is forgotten, because the row
 * leaves with it. In a profile with a rating limit the list needs the main profile's PIN each time.
 */
@Composable
internal fun AllowedServersRow(neighbour: FocusRequester, allowed: AllowedStreamCertificates? = StreamTrust.allowed) {
    if (allowed == null) return
    val entries by allowed.entries.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    if (entries.isEmpty() && !open) return
    SettingsActionRow(
        title = stringResource(R.string.certificate_allowed_title),
        subtitle = stringResource(R.string.certificate_allowed_hint),
        value = entries.size.toString(),
        onClick = { open = true },
        leadingIcon = Icons.Default.GppMaybe
    )
    if (open) SourcePinGuard(page = stringResource(R.string.certificate_allowed_title), onCancel = { open = false }, once = true) {
        AllowedServersDialog(allowed) {
            if (allowed.entries.value.isEmpty()) runCatching { neighbour.requestFocus() }
            open = false
        }
    }
}

/** The servers the viewer allowed although their certificate isn't right. It closes with the last one forgotten. */
@Composable
internal fun AllowedServersDialog(allowed: AllowedStreamCertificates, onDismiss: () -> Unit) {
    val entries by allowed.entries.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    LaunchedEffect(entries.isEmpty()) { if (entries.isEmpty()) onDismiss() }
    if (entries.isNotEmpty()) {
        AllowedServersList(entries.sortedByDescending { it.allowedAtMs }, { scope.launch { allowed.forget(it) } }, onDismiss)
    }
}

@Composable
internal fun AllowedServersList(
    entries: List<AllowedStreamCertificate>,
    onForget: (AllowedStreamCertificate) -> Unit,
    onDismiss: () -> Unit
) {
    val dates = remember { DateFormat.getDateInstance(DateFormat.MEDIUM) }
    var focusedRow by remember { mutableIntStateOf(0) }
    val rows = remember(entries.size) { List(entries.size) { FocusRequester() } }
    LaunchedEffect(rows) {
        withFrameNanos { }
        runCatching { rows[focusedRow.coerceIn(rows.indices)].requestFocus() }
    }
    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.certificate_allowed_title),
        subtitle = stringResource(R.string.certificate_allowed_hint),
        width = 560.dp
    ) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            entries.forEachIndexed { index, entry ->
                SettingsActionRow(
                    title = allowedServerName(entry),
                    subtitle = stringResource(
                        when (entry.problem) {
                            CertificateProblem.EXPIRED -> R.string.certificate_allowed_expired
                            CertificateProblem.NAME_MISMATCH -> R.string.certificate_allowed_other_name
                            CertificateProblem.UNTRUSTED -> R.string.certificate_allowed_unknown_issuer
                        },
                        dates.format(Date(entry.allowedAtMs))
                    ),
                    value = stringResource(R.string.certificate_allowed_forget),
                    trailingIcon = null,
                    onClick = { onForget(entry) },
                    onFocused = { focusedRow = index },
                    modifier = Modifier.focusRequester(rows[index])
                )
            }
        }
        SettingsDialogActionRow {
            SettingsDialogActionButton(text = stringResource(R.string.action_close), onClick = onDismiss)
        }
    }
}

/** Two servers of one add-on can only be told apart by their address. */
internal fun allowedServerName(entry: AllowedStreamCertificate): String =
    if (entry.label.equals(entry.site, ignoreCase = true)) entry.label else "${entry.label}, ${entry.site}"
