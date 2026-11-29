package com.nuvio.tv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.data.simkl.RewatchQuestion
import com.nuvio.tv.data.simkl.SimklRewatchConsentRepository
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionRow

/**
 * The rewatch question, asked before a playback begins and only where Simkl would open a session for it.
 * Nothing is written while it is open, and it never closes itself: a timeout would start the playback
 * without a decision.
 */
@Composable
fun RewatchPromptOverlay(
    repository: SimklRewatchConsentRepository,
    isLocalHost: Boolean = false
) {
    val question by repository.question.collectAsStateWithLifecycle()
    val localHostActive by repository.localHostActive.collectAsStateWithLifecycle()

    if (!isLocalHost && localHostActive) return

    question?.let { active ->
        LaunchedEffect(active) { repository.markQuestionShown() }
        RewatchQuestionDialog(
            question = active,
            onGrant = repository::grant,
            onDecline = repository::decline,
            onLeave = repository::dismiss
        )
    }
}

@Composable
private fun RewatchQuestionDialog(
    question: RewatchQuestion,
    onGrant: () -> Unit,
    onDecline: () -> Unit,
    onLeave: () -> Unit
) {
    val grantFocusRequester = remember(question) { FocusRequester() }
    var allowDeclineFocus by remember(question) { mutableStateOf(false) }

    LaunchedEffect(question) {
        // The first button would take the focus while this request waits; it stays out until Yes has it.
        runCatching { grantFocusRequester.requestFocusAfterFrames() }
        allowDeclineFocus = true
    }

    NuvioDialog(
        onDismiss = onLeave,
        title = stringResource(R.string.rewatch_prompt_title),
        subtitle = stringResource(R.string.rewatch_prompt_subtitle)
    ) {
        SettingsDialogActionRow {
            SettingsDialogActionButton(
                text = stringResource(R.string.rewatch_prompt_dismiss),
                onClick = onDecline,
                modifier = Modifier.focusProperties { canFocus = allowDeclineFocus }
            )
            SettingsDialogActionButton(
                text = stringResource(R.string.rewatch_prompt_confirm),
                onClick = onGrant,
                primary = true,
                modifier = Modifier.focusRequester(grantFocusRequester)
            )
        }
    }
}
