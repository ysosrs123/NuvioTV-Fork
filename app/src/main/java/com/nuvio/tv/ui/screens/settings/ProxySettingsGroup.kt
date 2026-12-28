@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.network.ArcProxy
import com.nuvio.tv.core.network.ProxyCheckResult
import com.nuvio.tv.core.network.ProxyInputProblem
import com.nuvio.tv.core.network.ProxyKind
import com.nuvio.tv.core.network.ProxyProblem
import com.nuvio.tv.core.network.ProxySettings
import com.nuvio.tv.core.network.canSaveProxy
import com.nuvio.tv.core.network.proxyInputProblem
import com.nuvio.tv.core.network.removesProxy
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.account.InputField
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The stream proxy rows, inside the Network group under DNS. */
@Composable
internal fun ProxySettingsRows() {
    val settings by ArcProxy.settings.collectAsStateWithLifecycle()
    var showDialog by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var checkResult by remember(settings) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val summary = "${settings.kind.label} · ${settings.address}"

    SettingsToggleRow(
        title = stringResource(R.string.proxy_title),
        subtitle = stringResource(R.string.proxy_subtitle),
        checked = settings.enabled,
        onToggle = {
            if (!settings.complete) showDialog = true else ArcProxy.setEnabled(!settings.enabled)
        }
    )
    SettingsActionRow(
        title = stringResource(R.string.proxy_server),
        subtitle = null,
        value = if (settings.complete) summary else stringResource(R.string.proxy_not_set),
        onClick = { showDialog = true }
    )
    if (settings.active) {
        SettingsNote(text = stringResource(R.string.proxy_note, settings.address))
        if (settings.kind == ProxyKind.SOCKS5) {
            SettingsNote(text = stringResource(R.string.proxy_note_socks_mpv), tone = SettingsNoteTone.Warning)
        }
        SettingsActionRow(
            title = stringResource(R.string.proxy_check),
            subtitle = stringResource(R.string.proxy_check_subtitle),
            value = if (checking) stringResource(R.string.servers_second_address_checking) else checkResult,
            trailingIcon = null,
            onClick = {
                if (!checking) {
                    checking = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { ArcProxy.check(settings, candidatePassword = null) }
                        checkResult = when (result) {
                            is ProxyCheckResult.Works -> context.getString(R.string.proxy_check_works, result.ms.toInt())
                            is ProxyCheckResult.Failed -> context.getString(
                                if (result.problem == ProxyProblem.REJECTED) R.string.proxy_check_rejected
                                else R.string.proxy_check_unreachable
                            )
                        }
                        checking = false
                    }
                }
            }
        )
    }

    if (showDialog) {
        ProxyServerDialog(current = settings, onDismiss = { showDialog = false })
    }
}

@Composable
private fun ProxyServerDialog(current: ProxySettings, onDismiss: () -> Unit) {
    var kind by remember { mutableStateOf(current.kind) }
    var host by remember { mutableStateOf(current.host) }
    var port by remember { mutableStateOf(current.port.takeIf { it > 0 }?.toString().orEmpty()) }
    var username by remember { mutableStateOf(current.username) }
    var password by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val keepsSavedPassword = current.hasUsername && username.trim() == current.username && password.isEmpty()

    val save = save@{
        if (checking) return@save
        if (removesProxy(host, current)) {
            ArcProxy.remove()
            password = ""
            onDismiss()
            return@save
        }
        when (proxyInputProblem(host, port)) {
            ProxyInputProblem.HOST -> { problem = R.string.proxy_invalid_host; return@save }
            ProxyInputProblem.PORT -> { problem = R.string.proxy_invalid_port; return@save }
            null -> Unit
        }
        val candidate = ProxySettings(
            enabled = current.enabled || !current.complete,
            kind = kind,
            host = host,
            port = port.trim().toInt(),
            username = username
        )
        val newPassword = if (keepsSavedPassword) null else password
        checking = true
        problem = null
        scope.launch {
            val result = withContext(Dispatchers.IO) { ArcProxy.check(candidate, newPassword) }
            checking = false
            when (result) {
                is ProxyCheckResult.Works -> {
                    ArcProxy.set(candidate, newPassword)
                    password = ""
                    onDismiss()
                }
                is ProxyCheckResult.Failed -> problem =
                    if (result.problem == ProxyProblem.REJECTED) R.string.proxy_failed_rejected
                    else R.string.proxy_failed_unreachable
            }
        }
    }

    NuvioDialog(
        onDismiss = { if (!checking) onDismiss() },
        title = stringResource(R.string.proxy_server),
        subtitle = stringResource(R.string.proxy_dialog_subtitle),
        width = 680.dp
    ) {
        Column(
            modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = NuvioTheme.spacing.xs),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
        ) {
            SettingsActionRow(
                title = stringResource(R.string.proxy_type),
                subtitle = null,
                value = kind.label,
                onClick = {
                    kind = if (kind == ProxyKind.HTTP) ProxyKind.SOCKS5 else ProxyKind.HTTP
                    problem = null
                }
            )
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
                ) {
                    ProxyField(label = stringResource(R.string.proxy_address), modifier = Modifier.weight(1f)) {
                        InputField(
                            value = host,
                            onValueChange = { host = it; problem = null },
                            placeholder = stringResource(R.string.proxy_address_hint),
                            keyboardType = KeyboardType.Uri,
                            imeAction = ImeAction.Next,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    ProxyField(label = stringResource(R.string.proxy_port), modifier = Modifier.width(150.dp)) {
                        InputField(
                            value = port,
                            onValueChange = { value -> port = value.filter(Char::isDigit).take(5); problem = null },
                            placeholder = if (kind == ProxyKind.SOCKS5) "1080" else "8080",
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Next,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
            ) {
                ProxyField(label = stringResource(R.string.proxy_username), modifier = Modifier.weight(1f)) {
                    InputField(
                        value = username,
                        onValueChange = { username = it; problem = null },
                        placeholder = stringResource(R.string.proxy_username),
                        imeAction = ImeAction.Next,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                ProxyField(label = stringResource(R.string.proxy_password_optional), modifier = Modifier.weight(1f)) {
                    InputField(
                        value = password,
                        onValueChange = { password = it; problem = null },
                        placeholder = if (current.hasUsername && username.trim() == current.username) {
                            stringResource(R.string.proxy_password_saved)
                        } else {
                            stringResource(R.string.proxy_password_optional)
                        },
                        keyboardType = KeyboardType.Password,
                        isPassword = true,
                        imeAction = ImeAction.Done,
                        // Only the button takes the proxy away: whoever empties the address to type another one may press Done here first.
                        onImeAction = { if (removesProxy(host, current)) problem = R.string.proxy_invalid_host else save() },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            problem?.let { res ->
                Text(
                    text = stringResource(res),
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.Error
                )
            }
        }
        SettingsDialogActionRow {
            SettingsDialogActionButton(
                text = stringResource(R.string.action_cancel),
                onClick = onDismiss,
                enabled = !checking
            )
            SettingsDialogActionButton(
                text = stringResource(
                    if (checking) R.string.servers_second_address_checking else R.string.servers_second_address_save
                ),
                onClick = { save() },
                primary = true,
                enabled = !checking && canSaveProxy(host, port, current)
            )
        }
    }
}

@Composable
private fun ProxyField(label: String, modifier: Modifier = Modifier, field: @Composable () -> Unit) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = NuvioTheme.colors.TextSecondary
        )
        field()
    }
}
