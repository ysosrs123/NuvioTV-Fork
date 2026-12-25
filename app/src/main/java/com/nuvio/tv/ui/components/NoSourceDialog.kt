package com.nuvio.tv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.ui.screens.addon.AddonManagementAccess
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames

/** What the active profile can do about having no source. */
internal enum class SourceHelp {
    ADD_HERE,
    /** Its add-ons are the main profile's, but media servers are its own. */
    SERVERS_ONLY,
    /** A profile with a rating limit is told who can add one, without a way there. */
    ASK_SOMEONE;

    companion object {
        fun of(profile: UserProfile?, hasRatingLimit: Boolean): SourceHelp = when {
            hasRatingLimit -> ASK_SOMEONE
            AddonManagementAccess.isReadOnly(profile) -> SERVERS_ONLY
            else -> ADD_HERE
        }
    }
}

@Composable
internal fun NoSourceHost(asking: MutableState<SourceHelp?>, onOpenAddons: () -> Unit, onOpenServers: () -> Unit) {
    val help = asking.value ?: return
    val firstRow = remember { FocusRequester() }
    val close = { asking.value = null }
    NuvioDialog(
        onDismiss = close,
        title = stringResource(R.string.no_source_title),
        subtitle = stringResource(
            when (help) {
                SourceHelp.ADD_HERE -> R.string.no_source_message
                SourceHelp.SERVERS_ONLY -> R.string.no_source_message_shared
                SourceHelp.ASK_SOMEONE -> R.string.no_source_message_limited
            }
        )
    ) {
        LaunchedEffect(Unit) { firstRow.requestFocusAfterFrames() }
        if (help == SourceHelp.ADD_HERE) {
            PanelActionRow(
                label = stringResource(R.string.addon_title),
                onClick = {
                    close()
                    onOpenAddons()
                },
                focusRequester = firstRow
            )
        }
        if (help != SourceHelp.ASK_SOMEONE) {
            PanelActionRow(
                label = stringResource(R.string.settings_media_servers),
                onClick = {
                    close()
                    onOpenServers()
                },
                focusRequester = firstRow.takeIf { help == SourceHelp.SERVERS_ONLY }
            )
        } else {
            PanelActionRow(label = stringResource(R.string.formats_ok), onClick = close, focusRequester = firstRow)
        }
    }
}
