package com.nuvio.tv.ui.components

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.R
import com.nuvio.tv.core.ratinglimit.SourcePin
import com.nuvio.tv.core.ratinglimit.SourcePinAnswer
import com.nuvio.tv.core.ratinglimit.SourcePinGate
import com.nuvio.tv.domain.model.UserProfile
import com.nuvio.tv.ui.screens.profile.ProfilePinOverlay
import com.nuvio.tv.ui.screens.profile.ProfilePinOverlayState
import com.nuvio.tv.ui.screens.settings.LocalSettingsJump
import com.nuvio.tv.ui.screens.settings.SettingsJumpTarget
import com.nuvio.tv.ui.theme.NuvioTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val FOCUS_FRAMES = 60

@HiltViewModel
class SourcePinViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gate: SourcePinGate
) : ViewModel() {
    /** An answer is not kept once nobody listens: the PIN may have been locked since. */
    val state: StateFlow<SourcePinAnswer> = gate.state.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000, replayExpirationMillis = 0),
        SourcePinAnswer.CHECKING
    )
    private val _working = MutableStateFlow(false)
    val working: StateFlow<Boolean> = _working.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    fun current(answer: SourcePinAnswer): SourcePin = gate.current(answer)

    fun clearError() {
        _error.value = null
    }

    fun submit(ask: SourcePin.Ask, pin: String, remember: Boolean, onRight: () -> Unit) {
        if (_working.value) return
        _working.value = true
        viewModelScope.launch {
            val answer = gate.verify(ask.owner, pin, remember)
            _working.value = false
            answer.onSuccess { verify ->
                _error.value = when {
                    verify.unlocked -> null
                    verify.retryAfterSeconds > 0 -> context.getString(R.string.profile_pin_locked, verify.retryAfterSeconds)
                    else -> context.getString(R.string.source_pin_wrong)
                }
                if (verify.unlocked) onRight()
            }.onFailure { _error.value = context.getString(R.string.profile_pin_verify_error) }
        }
    }
}

/**
 * Shows [content] at once, or in a profile with a rating limit only after the main profile's PIN. [page] names what
 * opens. With [paneFocus] the guard sits in a pane: the PIN covers the whole screen, and the pane holds that focus while
 * it waits, until the content takes it. With [once] the PIN counts for this [content] alone.
 */
@Composable
internal fun SourcePinGuard(
    page: String,
    onCancel: () -> Unit,
    paneFocus: FocusRequester? = null,
    once: Boolean = false,
    viewModel: SourcePinViewModel = hiltViewModel(),
    content: @Composable () -> Unit
) {
    val answer by viewModel.state.collectAsStateWithLifecycle()
    val state = viewModel.current(answer)
    var openedHere by remember { mutableStateOf(false) }
    var waited by remember { mutableStateOf(false) }
    val jump = LocalSettingsJump.current
    var jumpAfter by remember { mutableStateOf<SettingsJumpTarget?>(null) }
    val ask = (state as? SourcePin.Ask)?.takeIf { !openedHere }
    if (ask == null && (state != SourcePin.Checking || openedHere)) {
        content()
        if (waited && paneFocus != null) {
            LaunchedEffect(Unit) {
                for (frame in 0 until FOCUS_FRAMES) {
                    withFrameNanos { }
                    if (runCatching { paneFocus.requestFocus() }.getOrDefault(false)) break
                }
                jumpAfter?.let { jump?.start(it.entry, it.title) }
                jumpAfter = null
            }
        }
        return
    }
    DisposableEffect(Unit) {
        waited = true
        // A search result waits for the answer, not against the time a row normally gets to show up.
        if (paneFocus != null) jump?.target?.let {
            jumpAfter = it
            jump.giveUp()
        }
        viewModel.clearError()
        onDispose { }
    }
    if (paneFocus != null) Box(Modifier.fillMaxSize().focusRequester(paneFocus).focusable())
    if (ask == null) return
    val pin: @Composable () -> Unit = {
        val working by viewModel.working.collectAsStateWithLifecycle()
        val error by viewModel.error.collectAsStateWithLifecycle()
        val why = stringResource(R.string.source_pin_why, ask.profileName)
        OwnerPinPage(
            owner = ask.owner,
            heading = stringResource(R.string.source_pin_heading, ask.owner.name, page),
            support = if (once) why else why + " " + stringResource(R.string.source_pin_until),
            isWorking = working,
            errorMessage = error,
            onClearError = viewModel::clearError,
            onDismiss = onCancel,
            onSubmit = { viewModel.submit(ask, it, remember = !once) { if (once) openedHere = true } }
        )
    }
    if (paneFocus == null && !once) {
        pin()
        return
    }
    WholeScreenDialog(onCancel) { pin() }
}

@Composable
private fun OwnerPinPage(
    owner: UserProfile,
    heading: String,
    support: String,
    isWorking: Boolean,
    errorMessage: String?,
    onClearError: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) {
    Box(Modifier.fillMaxSize().background(NuvioTheme.colors.Background)) {
        ProfilePinOverlay(
            state = ProfilePinOverlayState.Ask(owner, heading, support),
            isWorking = isWorking,
            errorMessage = errorMessage,
            onClearError = onClearError,
            onDismiss = onDismiss,
            onSubmit = onSubmit
        )
    }
}

/** Asks for the main profile's PIN over the whole screen. */
@Composable
internal fun OwnerPinDialog(
    owner: UserProfile,
    heading: String,
    support: String,
    isWorking: Boolean,
    errorMessage: String?,
    onClearError: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) = WholeScreenDialog(onDismiss) {
    OwnerPinPage(owner, heading, support, isWorking, errorMessage, onClearError, onDismiss, onSubmit)
}

@Composable
private fun WholeScreenDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    PageDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        CompositionLocalProvider(LocalDensity provides density) { content() }
    }
}
