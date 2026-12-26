@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.ui.theme.NuvioTheme

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.account.InputField

@Composable
fun AnimeSkipSettingsContent(
    viewModel: AnimeSkipSettingsViewModel = hiltViewModel(),
    initialFocusRequester: FocusRequester? = null
) {
    val clientId by viewModel.clientId.collectAsStateWithLifecycle()
    val enabled by viewModel.enabled.collectAsStateWithLifecycle()
    var showDialog by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingsDetailHeader(
            title = stringResource(R.string.animeskip_title),
            subtitle = stringResource(R.string.animeskip_subtitle)
        )

        SettingsGroupCard(
            modifier = Modifier.fillMaxWidth().weight(1f)
        ) {
            val animeSkipListState = rememberLazyListState()
            SettingsJumpScroll(animeSkipListState, SettingsCategory.INTEGRATION)
            Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = animeSkipListState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = NuvioTheme.spacing.sm),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "animeskip_enabled") {
                    SettingsToggleRow(
                        title = stringResource(R.string.animeskip_enable_title),
                        subtitle = stringResource(R.string.animeskip_enable_subtitle),
                        checked = enabled,
                        onToggle = { viewModel.setEnabled(!enabled) },
                        modifier = Modifier
                            .padding(top = NuvioTheme.spacing.xxs)
                            .then(
                                if (initialFocusRequester != null) {
                            Modifier.focusRequester(initialFocusRequester)
                        } else {
                            Modifier
                        })
                    )
                }
                item(key = "animeskip_client_id") {
                    SettingsActionRow(
                        title = stringResource(R.string.animeskip_client_id_title),
                        subtitle = stringResource(R.string.animeskip_client_id_subtitle),
                        value = maskClientId(clientId, stringResource(R.string.mdblist_not_set)),
                        onClick = { showDialog = true },
                        enabled = enabled,
                        modifier = Modifier
                    )
                }
            }
            SettingsVerticalScrollIndicators(state = animeSkipListState)
            }
        }
    }

    if (showDialog) {
        AnimeSkipClientIdDialog(
            currentValue = clientId,
            viewModel = viewModel,
            onSaved = { showDialog = false },
            onClear = { viewModel.validateAndSave("") {}; showDialog = false },
            onDismiss = { showDialog = false }
        )
    }
}

@Composable
private fun AnimeSkipClientIdDialog(
    currentValue: String,
    viewModel: AnimeSkipSettingsViewModel,
    onSaved: () -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    var value by remember(currentValue) { mutableStateOf(currentValue) }
    var keyShown by remember { mutableStateOf(false) }
    val validating by viewModel.validating.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val invalidClientIdMsg = stringResource(R.string.animeskip_invalid_client_id)

    LaunchedEffect(Unit) {
        viewModel.validationError.collect {
            com.nuvio.tv.ui.components.ArcNotice.makeText(context, invalidClientIdMsg, Toast.LENGTH_SHORT).show()
        }
    }

    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.animeskip_dialog_title),
        subtitle = stringResource(R.string.animeskip_dialog_subtitle),
        width = 700.dp
    ) {
        InputField(
            value = value,
            onValueChange = { value = it },
            placeholder = stringResource(R.string.animeskip_dialog_placeholder),
            keyboardType = KeyboardType.Password,
            isPassword = !keyShown,
            modifier = Modifier.fillMaxWidth()
        )

        SettingsDialogActionRow {
            SettingsDialogActionButton(
                text = stringResource(if (keyShown) R.string.stream_list_hide else R.string.stream_list_show),
                onClick = { keyShown = !keyShown }
            )
            SettingsDialogActionButton(text = stringResource(R.string.action_cancel), onClick = onDismiss)
            SettingsDialogActionButton(text = stringResource(R.string.action_clear), onClick = onClear)
            SettingsDialogActionButton(
                text = stringResource(if (validating) R.string.action_saving else R.string.action_save),
                onClick = { if (!validating) viewModel.validateAndSave(value, onSaved) },
                primary = true
            )
        }
    }
}

private fun maskClientId(key: String, notSetLabel: String): String {
    val trimmed = key.trim()
    if (trimmed.isBlank()) return notSetLabel
    return if (trimmed.length <= 4) "••••" else "••••••${trimmed.takeLast(4)}"
}
