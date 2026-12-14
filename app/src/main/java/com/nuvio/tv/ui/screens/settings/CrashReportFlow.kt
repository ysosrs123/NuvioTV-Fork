@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import android.os.SystemClock
import androidx.annotation.StringRes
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.nuvio.tv.R
import com.nuvio.tv.data.repository.AppReportChoices
import com.nuvio.tv.data.repository.AppReportKind
import com.nuvio.tv.data.repository.AppReportRepository
import com.nuvio.tv.data.repository.ArcExitReports
import com.nuvio.tv.data.repository.ExitFinding
import com.nuvio.tv.data.repository.ExitRules
import com.nuvio.tv.data.repository.UnexpectedExit
import com.nuvio.tv.data.repository.UnexpectedExitKind
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.player.PlaybackIssueReportStatus
import com.nuvio.tv.ui.screens.player.ReadyToSendStep
import com.nuvio.tv.ui.screens.player.ReportEyebrow
import com.nuvio.tv.ui.screens.player.ReportHeading
import com.nuvio.tv.ui.screens.player.ReportNoteDialog
import com.nuvio.tv.ui.screens.player.ReportSentDialog
import com.nuvio.tv.ui.screens.player.WhatArcFoundStep
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal enum class CrashCheckAnswer { NothingFound, AndroidCannotTell }

internal fun ReportSendState.isFinished(): Boolean =
    status == PlaybackIssueReportStatus.Saved || (status == PlaybackIssueReportStatus.Sent && !code.isNullOrBlank())

@HiltViewModel
class CrashReportViewModel @Inject constructor(
    private val exits: ArcExitReports,
    private val reports: AppReportRepository
) : ViewModel() {
    private val _exit = MutableStateFlow<UnexpectedExit?>(null)
    val exit: StateFlow<UnexpectedExit?> = _exit.asStateFlow()

    private val _send = MutableStateFlow(ReportSendState())
    val send: StateFlow<ReportSendState> = _send.asStateFlow()

    private val _boxRuntime = MutableStateFlow(false)
    internal val boxRuntime: StateFlow<Boolean> = _boxRuntime.asStateFlow()

    private val _found = MutableStateFlow<ExitFinding?>(null)
    internal val found: StateFlow<ExitFinding?> = _found.asStateFlow()

    private val _answer = MutableStateFlow<CrashCheckAnswer?>(null)
    internal val answer: StateFlow<CrashCheckAnswer?> = _answer.asStateFlow()

    val promptEnabled: StateFlow<Boolean> = exits.promptEnabled

    private var nothingToOffer = false

    init {
        viewModelScope.launch { exits.load() }
    }

    suspend fun prepareOffer(): UnexpectedExit? {
        if (nothingToOffer) return null
        return exits.exitToOffer().also { if (it == null) nothingToOffer = true }
    }

    fun show(exit: UnexpectedExit) {
        if (_exit.value != null) return
        exits.markOffered(exit)
        nothingToOffer = true
        _send.value = ReportSendState()
        _boxRuntime.value = false
        _found.value = null
        _exit.value = exit
        if (exit.kind == UnexpectedExitKind.NativeCrash) {
            viewModelScope.launch { _boxRuntime.value = exits.boxRuntimeCrash(exit) }
        }
        if (exit.kind == UnexpectedExitKind.NativeCrash || exit.kind == UnexpectedExitKind.LowMemory) {
            viewModelScope.launch { _found.value = exits.whatArcFound(exit) }
        }
    }

    fun openFromSettings() {
        viewModelScope.launch {
            val found = exits.unreportedExit()
            when {
                found != null -> show(found)
                exits.androidTellsExits -> _answer.value = CrashCheckAnswer.NothingFound
                else -> _answer.value = CrashCheckAnswer.AndroidCannotTell
            }
        }
    }

    fun send(note: String, includeTrace: Boolean, checkShown: String?) {
        val exit = _exit.value ?: return
        if (_send.value.status == PlaybackIssueReportStatus.Sending) return
        _send.value = ReportSendState(PlaybackIssueReportStatus.Sending)
        viewModelScope.launch {
            val result = reports.submit(
                AppReportChoices(
                    kind = AppReportKind.Crash,
                    note = note.takeIf { it.isNotBlank() },
                    includeLog = includeTrace,
                    crash = exits.details(exit, includeTrace, checkShown = checkShown)
                )
            )
            result.onSuccess { exits.markReported(exit) }
            _send.value = result.fold(
                onSuccess = { it.toSendState() },
                onFailure = { ReportSendState(PlaybackIssueReportStatus.Failed, error = it.message ?: "Unable to send report") }
            )
        }
    }

    fun setPromptEnabled(enabled: Boolean) = exits.setPromptEnabled(enabled)

    fun dontAskAgain() {
        exits.setPromptEnabled(false)
        close()
    }

    fun close() {
        _exit.value = null
        _answer.value = null
        _boxRuntime.value = false
        _found.value = null
        _send.value = ReportSendState()
    }
}

/** A box that ran short while Arc was normal is proven outside Arc: no report, as on Home where the prompt stays quiet. */
internal fun crashFindingAllowsSend(finding: ExitFinding): Boolean = finding !is ExitFinding.LowMemory

/** The check shown before sending, by its report key; the box runtime notice comes first when both apply. */
internal fun crashCheckKey(boxRuntime: Boolean, found: ExitFinding?): String? =
    if (boxRuntime) ExitRules.BOX_RUNTIME_CHECK else found?.key

@StringRes
internal fun exitReasonText(kind: UnexpectedExitKind): Int = when (kind) {
    UnexpectedExitKind.Crash -> R.string.report_exit_crash
    UnexpectedExitKind.NativeCrash -> R.string.report_exit_native
    UnexpectedExitKind.NotResponding -> R.string.report_exit_not_responding
    UnexpectedExitKind.LowMemory -> R.string.report_exit_low_memory
}

@Composable
internal fun CrashPromptHost(
    canShow: Boolean,
    lastInteractionAt: StateFlow<Long>,
    viewModel: CrashReportViewModel = hiltViewModel(),
    statusViewModel: ReportStatusNoticeViewModel = hiltViewModel()
) {
    val view = LocalView.current
    val exitShowing by viewModel.exit.collectAsStateWithLifecycle()
    val changed by statusViewModel.changed.collectAsStateWithLifecycle()
    val notice by statusViewModel.notice.collectAsStateWithLifecycle()
    val listOpen by statusViewModel.listOpen.collectAsStateWithLifecycle()
    var crashChecked by remember { mutableStateOf(false) }
    val waitForQuietHome: suspend () -> Unit = {
        delay(HOME_SETTLE_MS)
        while (!view.hasWindowFocus() || SystemClock.elapsedRealtime() - lastInteractionAt.value < HOME_IDLE_MS) {
            delay(HOME_IDLE_POLL_MS)
        }
    }
    LaunchedEffect(canShow) {
        if (!canShow) return@LaunchedEffect
        val exit = viewModel.prepareOffer()
        if (exit != null) {
            waitForQuietHome()
            viewModel.show(exit)
        }
        crashChecked = true
    }
    val noticeDue = canShow && crashChecked && exitShowing == null && notice == null && !listOpen && changed.isNotEmpty()
    LaunchedEffect(noticeDue) {
        if (!noticeDue) return@LaunchedEffect
        waitForQuietHome()
        statusViewModel.show()
    }
    CrashReportDialogs(viewModel)
    notice?.let { ReportStatusNotice(it, onOpen = statusViewModel::openList, onLater = statusViewModel::later) }
    if (listOpen) {
        val reports by statusViewModel.reports.collectAsStateWithLifecycle()
        val checkEnabled by statusViewModel.checkEnabled.collectAsStateWithLifecycle()
        MyReportsDialog(reports, checkEnabled, onOpenReport = { statusViewModel.markViewed(it.code) }, onClose = statusViewModel::closeList)
    }
}

@Composable
internal fun CrashReportDialogs(viewModel: CrashReportViewModel) {
    val exit by viewModel.exit.collectAsStateWithLifecycle()
    val send by viewModel.send.collectAsStateWithLifecycle()
    val boxRuntime by viewModel.boxRuntime.collectAsStateWithLifecycle()
    val found by viewModel.found.collectAsStateWithLifecycle()
    exit?.let { current ->
        CrashReportFlow(
            exit = current,
            send = send,
            boxRuntime = boxRuntime,
            found = found,
            onSend = viewModel::send,
            onDontAsk = viewModel::dontAskAgain,
            onClose = viewModel::close
        )
    }
}

private enum class CrashStep { Offer, Check, Found, Ready }

@Composable
private fun CrashReportFlow(
    exit: UnexpectedExit,
    send: ReportSendState,
    boxRuntime: Boolean,
    found: ExitFinding?,
    onSend: (String, Boolean, String?) -> Unit,
    onDontAsk: () -> Unit,
    onClose: () -> Unit
) {
    if (send.isFinished()) {
        ReportSentDialog(send.code.takeUnless { send.status == PlaybackIssueReportStatus.Saved }, send.followUrl, started = false, onClose = onClose)
        return
    }
    var step by remember(exit) { mutableStateOf(CrashStep.Offer) }
    var checkShown by remember(exit) { mutableStateOf<String?>(null) }
    var note by remember(exit) { mutableStateOf("") }
    var includeTrace by remember(exit) { mutableStateOf(exit.hasTrace) }
    var noteOpen by remember(exit) { mutableStateOf(false) }
    val sending = send.status == PlaybackIssueReportStatus.Sending

    NuvioDialog(
        onDismiss = dismiss@{
            if (sending) return@dismiss
            if (step != CrashStep.Offer) step = CrashStep.Offer else onClose()
        },
        title = "",
        width = 640.dp,
        usePlatformDefaultWidth = false,
        solidWithoutBlur = true
    ) {
        when (step) {
            CrashStep.Offer -> CrashOfferStep(
                exit,
                onReport = {
                    checkShown = crashCheckKey(boxRuntime, found)
                    step = when {
                        boxRuntime -> CrashStep.Check
                        found != null -> CrashStep.Found
                        else -> CrashStep.Ready
                    }
                },
                onNotNow = onClose,
                onDontAsk = onDontAsk
            )
            CrashStep.Check -> BoxRuntimeCheckStep(onSendAnyway = { step = CrashStep.Ready }, onCancel = onClose)
            CrashStep.Found -> found?.let { finding ->
                ReportEyebrow()
                val sendOk = crashFindingAllowsSend(finding)
                WhatArcFoundStep(
                    title = stringResource(finding.titleRes()),
                    detail = finding.detail(),
                    hint = stringResource(if (sendOk) R.string.report_check_hint else R.string.report_check_blocked_hint_here),
                    row = null,
                    sendAllowed = sendOk,
                    onRow = {},
                    onSendAnyway = { step = CrashStep.Ready },
                    onCancel = onClose
                )
            }
            CrashStep.Ready -> {
                ReportEyebrow()
                ReadyToSendStep(
                    playbackRowTitle = stringResource(R.string.report_exit_item),
                    playbackRowHint = stringResource(R.string.report_exit_item_hint),
                    titleLabel = null,
                    showLogRow = exit.hasTrace,
                    logTitle = stringResource(R.string.report_exit_trace),
                    logHint = stringResource(R.string.report_exit_trace_hint),
                    logIncluded = includeTrace,
                    onToggleLog = { if (!sending) includeTrace = !includeTrace },
                    note = note,
                    noteHint = stringResource(R.string.report_item_note_hint),
                    onOpenNote = { noteOpen = true },
                    sending = sending,
                    failed = send.status == PlaybackIssueReportStatus.Failed,
                    error = send.error,
                    onSend = { onSend(note, includeTrace, checkShown) },
                    onCancel = onClose
                )
            }
        }
    }

    if (noteOpen) {
        ReportNoteDialog(
            current = note,
            onSave = {
                note = it
                noteOpen = false
            },
            onDismiss = { noteOpen = false }
        )
    }
}

@StringRes
private fun ExitFinding.titleRes(): Int = when (this) {
    is ExitFinding.LowMemory -> R.string.report_found_memory_title
    is ExitFinding.FirmwareCrash -> R.string.report_found_firmware_title
}

@Composable
private fun ExitFinding.detail(): String = when (this) {
    is ExitFinding.LowMemory -> stringResource(R.string.report_found_memory) + "\n" +
        stringResource(R.string.report_found_memory_facts, arcMb, (boxTotalMb + 512L) / 1024L, spareMb)
    is ExitFinding.FirmwareCrash -> stringResource(
        if (testFirmware) R.string.report_found_firmware_test else R.string.report_found_firmware, thread
    ) + "\n" + listOfNotNull(
        boxName,
        stringResource(R.string.report_found_firmware_test_label).takeIf { testFirmware },
        thread
    ).joinToString(" · ")
}

@Composable
private fun BoxRuntimeCheckStep(onSendAnyway: () -> Unit, onCancel: () -> Unit) {
    val sendButton = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { sendButton.requestFocus() }
    }
    ReportHeading(stringResource(R.string.report_check_title), stringResource(R.string.report_check_box_runtime))
    SettingsDialogActionRow {
        SettingsDialogActionButton(text = stringResource(R.string.action_cancel), onClick = onCancel)
        SettingsDialogActionButton(
            text = stringResource(R.string.report_check_send_anyway),
            onClick = onSendAnyway,
            modifier = Modifier.focusRequester(sendButton)
        )
    }
}

@Composable
private fun CrashOfferStep(
    exit: UnexpectedExit,
    onReport: () -> Unit,
    onNotNow: () -> Unit,
    onDontAsk: () -> Unit
) {
    val sendButton = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { sendButton.requestFocus() }
    }
    ReportHeading(
        stringResource(R.string.report_exit_title),
        "${stringResource(exitReasonText(exit.kind))} ${stringResource(R.string.report_exit_follow)}"
    )
    SettingsDialogActionRow {
        SettingsDialogActionButton(
            text = stringResource(R.string.report_exit_send),
            onClick = onReport,
            primary = true,
            modifier = Modifier.focusRequester(sendButton)
        )
        SettingsDialogActionButton(text = stringResource(R.string.report_exit_not_now), onClick = onNotNow)
        SettingsDialogActionButton(text = stringResource(R.string.report_exit_dont_ask), onClick = onDontAsk)
    }
}

private const val HOME_SETTLE_MS = 5_000L
private const val HOME_IDLE_MS = 4_000L
private const val HOME_IDLE_POLL_MS = 500L
