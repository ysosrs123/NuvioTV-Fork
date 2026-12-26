package com.nuvio.tv.ui.screens.account

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.R
import com.nuvio.tv.core.ratinglimit.SignOutPin
import com.nuvio.tv.core.ratinglimit.SignOutPinGate
import com.nuvio.tv.ui.components.OwnerPinDialog
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class SignOutPinViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gate: SignOutPinGate
) : ViewModel() {
    private val _asked = MutableStateFlow<SignOutPin?>(null)
    val asked: StateFlow<SignOutPin?> = _asked.asStateFlow()
    private val _working = MutableStateFlow(false)
    val working: StateFlow<Boolean> = _working.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    private val _limitOnBox = MutableStateFlow(gate.limitSeen)
    val limitOnBox: StateFlow<Boolean> = _limitOnBox.asStateFlow()
    private var signOut: (() -> Unit)? = null
    private var asking: Job? = null

    fun lookForLimits() {
        viewModelScope.launch { _limitOnBox.value = gate.limitOnBox() }
    }

    /** Runs [signOut] at once, or after the main profile's PIN when a profile on this box has a rating limit. */
    fun before(signOut: () -> Unit) {
        if (asking?.isActive == true || _asked.value != null) return
        if (!gate.mayAsk) return signOut()
        asking = viewModelScope.launch {
            val pin = gate.needed()
            if (pin == null) {
                signOut()
            } else {
                this@SignOutPinViewModel.signOut = signOut
                _error.value = null
                _asked.value = pin
            }
        }
    }

    fun clearError() {
        _error.value = null
    }

    fun cancel() {
        _asked.value = null
        signOut = null
    }

    fun submit(pin: String) {
        val asked = _asked.value ?: return
        if (_working.value) return
        _working.value = true
        viewModelScope.launch {
            val answer = gate.verify(asked.owner, pin)
            _working.value = false
            answer.onSuccess { verify ->
                _error.value = when {
                    verify.unlocked -> null
                    verify.retryAfterSeconds > 0 -> context.getString(R.string.profile_pin_locked, verify.retryAfterSeconds)
                    else -> context.getString(R.string.source_pin_wrong)
                }
                if (verify.unlocked) {
                    val next = signOut
                    cancel()
                    next?.invoke()
                }
            }.onFailure { _error.value = context.getString(R.string.scout_question_error_network) }
        }
    }
}

/** The PIN page over everything, while [viewModel] waits for the main profile's PIN. */
@Composable
internal fun SignOutPinQuestion(viewModel: SignOutPinViewModel) {
    val asked by viewModel.asked.collectAsStateWithLifecycle()
    val pin = asked ?: return
    val working by viewModel.working.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    OwnerPinDialog(
        owner = pin.owner,
        heading = stringResource(R.string.sign_out_pin_heading, pin.owner.name),
        support = stringResource(R.string.source_pin_why, pin.limitedName),
        isWorking = working,
        errorMessage = error,
        onClearError = viewModel::clearError,
        onDismiss = viewModel::cancel,
        onSubmit = viewModel::submit
    )
}
