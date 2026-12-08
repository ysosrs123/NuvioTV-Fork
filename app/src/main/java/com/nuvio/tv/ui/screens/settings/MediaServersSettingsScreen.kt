@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Dns
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.data.mediaserver.ServerConnection
import com.nuvio.tv.data.mediaserver.ServerFailure
import com.nuvio.tv.data.mediaserver.serverLogoRes
import com.nuvio.tv.data.mediaserver.sortedByTypeThenName
import com.nuvio.tv.data.mediaserver.plex.PlexProvider
import com.nuvio.tv.data.mediaserver.silo.SiloNativeProvider
import com.nuvio.tv.data.mediaserver.silo.SiloProvider
import com.nuvio.tv.ui.theme.NuvioTheme

@Composable
internal fun MediaServersSettingsContent(
    initialFocusRequester: FocusRequester?,
    onOpenServer: (String) -> Unit,
    viewModel: MediaServersViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    var signIn by remember { mutableStateOf<ServerSignInRequest?>(null) }
    var siloSetup by remember { mutableStateOf(false) }
    var plexSignIn by remember { mutableStateOf(false) }
    var confirmRemoveFromAccount by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val connections = remember(uiState.connections) {
        uiState.connections.sortedByTypeThenName { viewModel.provider(it)?.displayName ?: it.providerId }
    }
    val focusModifier = initialFocusRequester?.let { Modifier.focusRequester(it) } ?: Modifier

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingsDetailHeader(
            title = stringResource(R.string.settings_media_servers),
            subtitle = stringResource(R.string.settings_media_servers_subtitle)
        )
        SettingsGroupCard(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val listState = rememberLazyListState()
            Box(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = NuvioTheme.spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(if (isV2Settings()) 4.dp else 10.dp)
                ) {
                    item(key = "servers_label") { ServerSectionLabel(stringResource(R.string.servers_section_connected)) }
                    if (connections.isEmpty()) {
                        item(key = "servers_empty") {
                            Text(
                                text = stringResource(R.string.servers_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = NuvioTheme.colors.TextSecondary,
                                modifier = Modifier.padding(horizontal = NuvioTheme.spacing.sm)
                            )
                        }
                    }
                    items(connections, key = { "server_${it.id}" }) { connection ->
                        SettingsActionRow(
                            title = connection.shownName,
                            subtitle = connection.statusText(
                                providerName = connection.kindLabel(viewModel),
                                failure = uiState.failures[connection.id],
                                user = connection.userLabel(viewModel)
                            ),
                            onClick = { onOpenServer(connection.id) },
                            leadingIcon = Icons.Default.Dns.takeIf { serverLogoRes(connection.providerId) == null },
                            leadingRawIconRes = serverLogoRes(connection.providerId),
                            modifier = if (connection == connections.first()) focusModifier else Modifier
                        )
                    }
                    item(key = "servers_add_label") { ServerSectionLabel(stringResource(R.string.servers_section_add)) }
                    items(viewModel.addableProviders, key = { "provider_${it.id}" }) { provider ->
                        SettingsActionRow(
                            title = provider.displayName,
                            subtitle = when (provider.id) {
                                SiloProvider.ID -> stringResource(R.string.servers_add_silo_description)
                                PlexProvider.ID -> stringResource(R.string.servers_add_plex_description)
                                else -> stringResource(R.string.servers_add_description, provider.displayName)
                            },
                            onClick = {
                                when (provider.id) {
                                    SiloProvider.ID -> siloSetup = true
                                    PlexProvider.ID -> plexSignIn = true
                                    else -> signIn = ServerSignInRequest(provider)
                                }
                            },
                            leadingIcon = Icons.Default.Dns.takeIf { serverLogoRes(provider.id) == null },
                            leadingRawIconRes = serverLogoRes(provider.id),
                            modifier = if (connections.isEmpty() && provider == viewModel.addableProviders.first()) focusModifier else Modifier
                        )
                    }
                    item(key = "servers_display_label") { ServerSectionLabel(stringResource(R.string.settings_stream_display_section)) }
                    item(key = "servers_source_details") {
                        SettingsActionRow(
                            title = stringResource(R.string.servers_source_details),
                            subtitle = stringResource(R.string.servers_source_details_description),
                            value = stringResource(
                                if (uiState.fullSourceText) R.string.servers_source_details_full else R.string.servers_source_details_clean
                            ),
                            onClick = { viewModel.setFullSourceText(!uiState.fullSourceText) }
                        )
                    }
                    item(key = "servers_show_logos") {
                        SettingsToggleRow(
                            title = stringResource(R.string.servers_show_logos),
                            subtitle = stringResource(R.string.servers_show_logos_description),
                            checked = uiState.showServerLogos,
                            onToggle = { viewModel.setShowServerLogos(!uiState.showServerLogos) }
                        )
                    }
                    item(key = "servers_account_label") { ServerSectionLabel(stringResource(R.string.servers_section_account)) }
                    item(key = "servers_account_sync") {
                        SettingsToggleRow(
                            title = stringResource(R.string.servers_account_sync),
                            subtitle = stringResource(R.string.servers_account_sync_description),
                            checked = uiState.syncEnabled,
                            onToggle = { viewModel.setSyncEnabled(!uiState.syncEnabled) }
                        )
                    }
                    item(key = "servers_account_remove") {
                        SettingsActionRow(
                            title = stringResource(R.string.servers_account_remove),
                            subtitle = stringResource(R.string.servers_account_remove_description),
                            leadingIcon = Icons.Default.CloudOff,
                            onClick = { confirmRemoveFromAccount = true }
                        )
                    }
                }
                SettingsVerticalScrollIndicators(state = listState)
            }
        }
    }

    if (confirmRemoveFromAccount) {
        NuvioDialog(
            onDismiss = { confirmRemoveFromAccount = false },
            title = stringResource(R.string.servers_account_remove_confirm_title),
            subtitle = stringResource(R.string.servers_account_remove_description)
        ) {
            SettingsDialogActionRow {
                SettingsDialogActionButton(
                    text = stringResource(R.string.action_cancel),
                    onClick = { confirmRemoveFromAccount = false }
                )
                SettingsDialogActionButton(
                    text = stringResource(R.string.servers_account_remove_confirm),
                    onClick = {
                        confirmRemoveFromAccount = false
                        viewModel.removeFromAccount { removed ->
                            val message = if (removed) R.string.servers_account_removed else R.string.servers_account_remove_failed
                            com.nuvio.tv.ui.components.ArcNotice.makeText(context, context.getString(message), Toast.LENGTH_SHORT).show()
                        }
                    },
                    primary = true
                )
            }
        }
    }

    if (siloSetup) {
        SiloSetupDialog(
            viewModel = viewModel,
            onJellyfinCompatible = { address ->
                siloSetup = false
                viewModel.providers.firstOrNull { it.id == SiloProvider.ID }?.let { signIn = ServerSignInRequest(it, address = address) }
            },
            onConnected = { connection ->
                siloSetup = false
                onOpenServer(connection.id)
            },
            onDismiss = { siloSetup = false }
        )
    }

    if (plexSignIn) {
        PlexSignInDialog(
            viewModel = viewModel,
            onConnected = { connection ->
                plexSignIn = false
                onOpenServer(connection.id)
            },
            onDismiss = { plexSignIn = false }
        )
    }

    signIn?.let { request ->
        ServerSignInDialog(
            request = request,
            viewModel = viewModel,
            onConnected = { connection ->
                signIn = null
                onOpenServer(connection.id)
            },
            onDismiss = { signIn = null }
        )
    }
}

@Composable
internal fun ServerSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        letterSpacing = 1.4.sp,
        color = NuvioTheme.colors.TextTertiary,
        modifier = Modifier.padding(start = 14.dp, top = NuvioTheme.spacing.sm)
    )
}

@Composable
internal fun ServerConnection.statusText(providerName: String, failure: ServerFailure?, user: String = userName): String {
    val identity = stringResource(R.string.servers_signed_in_as, providerName, user)
    return listOfNotNull(identity, statusLabel(failure)).joinToString(" · ")
}

/** Silo says which way it is connected; other servers just their name. */
@Composable
internal fun ServerConnection.kindLabel(viewModel: MediaServersViewModel): String {
    val name = viewModel.provider(this)?.displayName ?: providerId
    val method = when (providerId) {
        SiloNativeProvider.ID -> stringResource(R.string.silo_method_native)
        SiloProvider.ID -> stringResource(R.string.silo_method_jellyfin)
        else -> return name
    }
    return "$name · $method"
}

@Composable
internal fun ServerConnection.userLabel(viewModel: MediaServersViewModel): String =
    viewModel.siloProfileName(this)?.let { stringResource(R.string.silo_user_profile, userName, it) }
        ?: viewModel.plexUserName(this)?.takeIf { it != userName }?.let { stringResource(R.string.silo_user_profile, userName, it) }
        ?: userName

@Composable
internal fun ServerConnection.statusLabel(failure: ServerFailure?): String? = when {
    !enabled -> stringResource(R.string.servers_status_disabled)
    failure == ServerFailure.AUTH_REQUIRED -> stringResource(R.string.servers_status_auth)
    failure == ServerFailure.UNREACHABLE -> stringResource(R.string.servers_status_unreachable)
    else -> null
}
