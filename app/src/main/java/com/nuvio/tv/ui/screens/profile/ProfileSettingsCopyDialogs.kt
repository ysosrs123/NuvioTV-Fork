@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.profile

import com.nuvio.tv.ui.components.dialogButtons
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.light.Button
import com.nuvio.tv.ui.light.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.originalLookTab
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.components.ArcLook
import com.nuvio.tv.ui.v2.components.arcControlFocusContent
import com.nuvio.tv.ui.v2.components.arcLook

@Composable
internal fun ProfileSettingsSourceDialog(
    profiles: List<UserProfile>,
    selectedSourceProfileId: Int?,
    copyProviderCredentials: Boolean,
    copyServerSignIns: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (sourceProfileId: Int?, copyProviderCredentials: Boolean, copyServerSignIns: Boolean) -> Unit
) {
    var pendingSourceProfileId by remember(selectedSourceProfileId) {
        mutableStateOf(selectedSourceProfileId)
    }
    var pendingCopyProviderCredentials by remember(copyProviderCredentials) {
        mutableStateOf(copyProviderCredentials)
    }
    var pendingCopyServerSignIns by remember(copyServerSignIns) {
        mutableStateOf(copyServerSignIns)
    }
    val focusRequester = remember { FocusRequester() }
    val selectedIndex = selectedSourceProfileId
        ?.let { selectedId -> profiles.indexOfFirst { it.id == selectedId }.takeIf { it >= 0 } }
        ?.plus(1)
        ?: 0
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex)

    LaunchedEffect(Unit) {
        repeat(2) { withFrameNanos { } }
        runCatching { focusRequester.requestFocus() }
    }

    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.profile_copy_settings_setup_title),
        subtitle = stringResource(R.string.profile_copy_settings_setup_subtitle),
        width = 520.dp,
        solidWithoutBlur = true
    ) {
        LazyColumn(
            contentPadding = PaddingValues(vertical = NuvioTheme.spacing.sm),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(
                    max = NuvioTheme.spacing.lg + NuvioTheme.sizes.buttons.defaultHeight * 2 +
                        NuvioTheme.spacing.sm
                ),
            state = listState,
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            item(key = "start_fresh") {
                SourceProfileButton(
                    text = stringResource(R.string.profile_copy_settings_start_fresh),
                    selected = pendingSourceProfileId == null,
                    modifier = if (selectedSourceProfileId == null) {
                        Modifier.focusRequester(focusRequester)
                    } else {
                        Modifier
                    },
                    onClick = {
                        pendingSourceProfileId = null
                        pendingCopyProviderCredentials = false
                    }
                )
            }
            items(profiles, key = UserProfile::id) { profile ->
                SourceProfileButton(
                    text = profile.copySourceLabel(),
                    selected = profile.id == pendingSourceProfileId,
                    modifier = if (profile.id == selectedSourceProfileId) {
                        Modifier.focusRequester(focusRequester)
                    } else {
                        Modifier
                    },
                    onClick = { pendingSourceProfileId = profile.id }
                )
            }
        }
        if (pendingSourceProfileId != null) {
            SourceProfileButton(
                text = if (pendingCopyProviderCredentials) {
                    stringResource(R.string.profile_copy_settings_credentials_on)
                } else {
                    stringResource(R.string.profile_copy_settings_credentials_off)
                },
                selected = pendingCopyProviderCredentials,
                onClick = {
                    pendingCopyProviderCredentials = !pendingCopyProviderCredentials
                }
            )
            if (pendingCopyProviderCredentials) {
                ServerSignInsButton(
                    copy = pendingCopyServerSignIns,
                    onClick = { pendingCopyServerSignIns = !pendingCopyServerSignIns }
                )
            }
        }
        Text(
            text = stringResource(R.string.profile_copy_settings_exclusions),
            color = NuvioTheme.colors.TextTertiary,
            style = MaterialTheme.typography.bodySmall
        )
        Row(
            modifier = Modifier.dialogButtons().fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(
                NuvioTheme.components.dialog.actionSpacing
            )
        ) {
            SourceProfileButton(
                text = stringResource(R.string.profile_cancel),
                selected = false,
                modifier = Modifier.weight(1f),
                onClick = onDismiss
            )
            SourceProfileButton(
                text = stringResource(R.string.profile_copy_settings_apply),
                selected = true,
                modifier = Modifier.weight(1f),
                onClick = {
                    onConfirm(
                        pendingSourceProfileId,
                        pendingCopyProviderCredentials,
                        pendingCopyProviderCredentials && pendingCopyServerSignIns
                    )
                }
            )
        }
    }
}

@Composable
internal fun CopyProfileSettingsDialog(
    profiles: List<UserProfile>,
    targetProfile: UserProfile,
    isCopying: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onCopy: (sourceProfileId: Int, copyProviderCredentials: Boolean, copyServerSignIns: Boolean) -> Unit
) {
    val sourceProfiles = remember(profiles, targetProfile.id) {
        profiles.filterNot { it.id == targetProfile.id }
    }
    val defaultSourceId = remember(sourceProfiles, targetProfile.id) {
        sourceProfiles.firstOrNull { it.isPrimary }?.id ?: sourceProfiles.firstOrNull()?.id
    }
    var selectedSourceId by remember(sourceProfiles, targetProfile.id) {
        mutableStateOf(defaultSourceId)
    }
    var copyProviderCredentials by remember(targetProfile.id) { mutableStateOf(false) }
    var copyServerSignIns by remember(targetProfile.id) { mutableStateOf(false) }
    val focusRequester = remember(targetProfile.id) { FocusRequester() }

    LaunchedEffect(targetProfile.id) {
        repeat(2) { withFrameNanos { } }
        runCatching { focusRequester.requestFocus() }
    }

    NuvioDialog(
        onDismiss = { if (!isCopying) onDismiss() },
        title = stringResource(R.string.profile_copy_settings_title, targetProfile.name),
        subtitle = stringResource(R.string.profile_copy_settings_subtitle),
        width = 560.dp,
        solidWithoutBlur = true
    ) {
        Text(
            text = stringResource(R.string.profile_copy_settings_from),
            color = NuvioTheme.colors.TextSecondary,
            fontWeight = FontWeight.SemiBold
        )
        LazyColumn(
            contentPadding = PaddingValues(vertical = NuvioTheme.spacing.sm),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(
                    max = NuvioTheme.spacing.lg + NuvioTheme.sizes.buttons.defaultHeight * 2 +
                        NuvioTheme.spacing.sm
                ),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            items(sourceProfiles, key = UserProfile::id) { profile ->
                SourceProfileButton(
                    text = profile.copySourceLabel(),
                    selected = profile.id == selectedSourceId,
                    enabled = !isCopying,
                    modifier = if (profile.id == defaultSourceId) {
                        Modifier.focusRequester(focusRequester)
                    } else {
                        Modifier
                    },
                    onClick = { selectedSourceId = profile.id }
                )
            }
        }
        SourceProfileButton(
            text = if (copyProviderCredentials) {
                stringResource(R.string.profile_copy_settings_credentials_on)
            } else {
                stringResource(R.string.profile_copy_settings_credentials_off)
            },
            selected = copyProviderCredentials,
            enabled = !isCopying,
            onClick = { copyProviderCredentials = !copyProviderCredentials }
        )
        if (copyProviderCredentials) {
            ServerSignInsButton(
                copy = copyServerSignIns,
                enabled = !isCopying,
                onClick = { copyServerSignIns = !copyServerSignIns }
            )
        }
        Text(
            text = if (copyProviderCredentials && copyServerSignIns) {
                stringResource(R.string.profile_copy_server_sign_ins_note) + " " +
                    stringResource(R.string.profile_copy_settings_exclusions)
            } else {
                stringResource(R.string.profile_copy_settings_details)
            },
            color = NuvioTheme.colors.TextTertiary,
            style = MaterialTheme.typography.bodySmall
        )
        if (errorMessage != null) {
            Text(
                text = errorMessage,
                color = NuvioTheme.colors.Error,
                style = MaterialTheme.typography.bodySmall
            )
        }
        Row(
            modifier = Modifier.dialogButtons().fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(
                NuvioTheme.components.dialog.actionSpacing
            )
        ) {
            SourceProfileButton(
                text = stringResource(R.string.profile_cancel),
                onClick = onDismiss,
                enabled = !isCopying,
                modifier = Modifier.weight(1f),
                selected = false
            )
            SourceProfileButton(
                text = if (isCopying) {
                    stringResource(R.string.profile_copy_settings_copying)
                } else {
                    stringResource(R.string.profile_copy_settings_action)
                },
                onClick = {
                    selectedSourceId?.let { sourceProfileId ->
                        onCopy(sourceProfileId, copyProviderCredentials, copyProviderCredentials && copyServerSignIns)
                    }
                },
                enabled = selectedSourceId != null && !isCopying,
                modifier = Modifier.weight(1f),
                selected = true
            )
        }
    }
}

@Composable
private fun ServerSignInsButton(copy: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    SourceProfileButton(
        text = stringResource(
            if (copy) R.string.profile_copy_server_sign_ins_on else R.string.profile_copy_server_sign_ins_off
        ),
        selected = copy,
        enabled = enabled,
        onClick = onClick
    )
}

@Composable
private fun SourceProfileButton(
    text: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    if (com.nuvio.tv.ui.v2.appearance.LocalV2Appearance.current != null) {
        com.nuvio.tv.ui.v2.components.NuvioActionPill(
            onClick = onClick,
            modifier = modifier.fillMaxWidth(),
            enabled = enabled,
            containerColor = if (selected) NuvioTheme.colors.Secondary.copy(alpha = 0.24f) else null
        ) {
            Text(
                text = text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        return
    }
    if (arcLook() != ArcLook.STANDARD) {
        var focused by remember { mutableStateOf(false) }
        val card = NuvioTheme.colors.BackgroundCard
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = modifier.fillMaxWidth()
                .onFocusChanged { focused = it.isFocused }
                .originalLookTab(focused && enabled, selected, CircleShape) { card },
            shape = ButtonDefaults.shape(CircleShape),
            colors = ButtonDefaults.colors(
                containerColor = Color.Transparent,
                focusedContainerColor = Color.Transparent,
                disabledContainerColor = Color.Transparent,
                contentColor = NuvioTheme.colors.TextPrimary,
                focusedContentColor = arcControlFocusContent(NuvioTheme.colors.TextPrimary)
            )
        ) {
            Text(
                text = text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        return
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxWidth(),
        colors = ButtonDefaults.colors(
            containerColor = if (selected) {
                NuvioTheme.colors.Secondary
            } else {
                NuvioTheme.colors.BackgroundCard
            },
            contentColor = if (selected) {
                NuvioTheme.colors.OnSecondary
            } else {
                NuvioTheme.colors.TextPrimary
            },
            focusedContainerColor = if (selected) {
                NuvioTheme.colors.SecondaryVariant
            } else {
                NuvioTheme.colors.FocusBackground
            },
            focusedContentColor = if (selected) {
                NuvioTheme.colors.OnSecondaryVariant
            } else {
                NuvioTheme.colors.FocusContent
            }
        )
    ) {
        Text(
            text = text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun UserProfile.copySourceLabel(): String {
    return if (isPrimary) {
        stringResource(R.string.profile_copy_settings_primary_source, name)
    } else {
        name
    }
}
