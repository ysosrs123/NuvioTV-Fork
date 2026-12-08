@file:OptIn(ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.nuvio.tv.R
import com.nuvio.tv.data.repository.AppReportChoices
import com.nuvio.tv.data.repository.AppReportKind
import com.nuvio.tv.data.repository.ReportStatus
import com.nuvio.tv.ui.components.ArcNotice
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.NuvioScrollDefaults
import com.nuvio.tv.ui.screens.player.PlaybackIssueReportStatus
import com.nuvio.tv.ui.screens.player.ReadyToSendStep
import com.nuvio.tv.ui.screens.player.ReportEyebrow
import com.nuvio.tv.ui.screens.player.ReportHeading
import com.nuvio.tv.ui.screens.player.ReportNoteDialog
import com.nuvio.tv.ui.screens.player.ReportSentDialog
import com.nuvio.tv.ui.theme.NuvioTheme

internal enum class ReportWhere(val key: String, @StringRes val label: Int) {
    Home("home_rows", R.string.report_where_home),
    Search("search", R.string.report_where_search),
    TitlePage("title_or_sources", R.string.report_where_title_page),
    Settings("settings", R.string.report_where_settings),
    SignIn("sign_in_or_sync", R.string.report_where_sign_in),
    Addons("addons", R.string.report_where_addons),
    MediaServers("media_servers", R.string.report_where_servers),
    WatchParty("watch_party", R.string.report_where_party),
    BuiltInUsenet("built_in_usenet", R.string.usenet_builtin_addon_title),
    Elsewhere("somewhere_else", R.string.report_where_other)
}

private enum class ReportDialogKind { PlaybackHint, Bug, Idea, SentList }

private enum class ReportFormStep { Where, Note, Ready }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ReportProblemSettingsContent(
    initialFocusRequester: FocusRequester?,
    viewModel: ReportProblemSettingsViewModel = hiltViewModel(),
    crashViewModel: CrashReportViewModel = hiltViewModel()
) {
    val recorderEnabled by viewModel.recorderEnabled.collectAsStateWithLifecycle()
    val reportButtonsOn by viewModel.reportButtonsOn.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val sentReports by viewModel.sentReports.collectAsStateWithLifecycle()
    val checkEnabled by viewModel.checkEnabled.collectAsStateWithLifecycle()
    val send by viewModel.send.collectAsStateWithLifecycle()
    val askAfterExit by crashViewModel.promptEnabled.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf<ReportDialogKind?>(null) }
    val open: (ReportDialogKind) -> Unit = { kind ->
        viewModel.resetSend()
        dialog = kind
    }
    val close: () -> Unit = {
        viewModel.resetSend()
        dialog = null
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md)
    ) {
        SettingsDetailHeader(
            title = stringResource(R.string.report_panel_title),
            subtitle = stringResource(R.string.report_settings_subtitle)
        )
        CompositionLocalProvider(LocalBringIntoViewSpec provides NuvioScrollDefaults.smoothScrollSpec) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.md),
                contentPadding = PaddingValues(vertical = NuvioTheme.spacing.sm)
            ) {
                item(key = "report") {
                    SettingsGroupCard(title = stringResource(R.string.report_group_choose)) {
                        SettingsActionRow(
                            title = stringResource(R.string.report_row_playback),
                            subtitle = stringResource(R.string.report_row_playback_hint),
                            onClick = { open(ReportDialogKind.PlaybackHint) },
                            modifier = if (initialFocusRequester != null) Modifier.focusRequester(initialFocusRequester) else Modifier
                        )
                        SettingsActionRow(
                            title = stringResource(R.string.report_row_bug),
                            subtitle = stringResource(R.string.report_row_bug_hint),
                            onClick = { open(ReportDialogKind.Bug) }
                        )
                        SettingsActionRow(
                            title = stringResource(R.string.report_row_idea),
                            subtitle = stringResource(R.string.report_row_idea_hint),
                            onClick = { open(ReportDialogKind.Idea) }
                        )
                        SettingsActionRow(
                            title = stringResource(R.string.report_row_crash),
                            subtitle = stringResource(R.string.report_row_crash_hint),
                            onClick = crashViewModel::openFromSettings
                        )
                    }
                }
                item(key = "options") {
                    SettingsGroupCard(title = stringResource(R.string.report_group_options)) {
                        SettingsToggleRow(
                            title = stringResource(R.string.report_recorder_title),
                            subtitle = stringResource(R.string.report_recorder_hint),
                            checked = recorderEnabled,
                            onToggle = { viewModel.setRecorderEnabled(!recorderEnabled) }
                        )
                        SettingsToggleRow(
                            title = stringResource(R.string.report_exit_prompt_title),
                            subtitle = stringResource(R.string.report_exit_prompt_hint),
                            checked = askAfterExit,
                            onToggle = { crashViewModel.setPromptEnabled(!askAfterExit) }
                        )
                        SettingsToggleRow(
                            title = stringResource(R.string.report_follow_title),
                            subtitle = stringResource(R.string.report_follow_hint),
                            checked = checkEnabled,
                            onToggle = { viewModel.setCheckEnabled(!checkEnabled) }
                        )
                        val newCount = sentReports.count { it.isNew }
                        val latest = sentReports.firstOrNull { it.isNew } ?: sentReports.firstOrNull()
                        SettingsActionRow(
                            title = stringResource(R.string.report_sent_list_title),
                            subtitle = latest?.let {
                                if (it.followed && it.status != ReportStatus.Sent) {
                                    stringResource(R.string.report_my_reports_latest, it.code, reportStatusText(it.status, it.fixedIn))
                                } else {
                                    stringResource(R.string.report_sent_list_latest, it.code, reportAge(it.timeMs))
                                }
                            } ?: stringResource(R.string.report_sent_list_empty),
                            value = if (newCount > 0) {
                                pluralStringResource(R.plurals.report_my_reports_new, newCount, newCount)
                            } else {
                                sentReports.size.takeIf { it > 0 }?.toString()
                            },
                            valueColor = if (newCount > 0) NuvioTheme.colors.Secondary else NuvioTheme.colors.TextSecondary,
                            onClick = { open(ReportDialogKind.SentList) }
                        )
                    }
                }
            }
        }
    }

    when (dialog) {
        ReportDialogKind.PlaybackHint -> {
            val needsSwitch = playbackHintNeedsSwitch(reportButtonsOn)
            ReportHintDialog(
                title = stringResource(R.string.report_row_playback),
                message = stringResource(
                    if (needsSwitch) R.string.report_playback_switch_off_message else R.string.report_playback_dialog_message
                ),
                onClose = close,
                actionText = if (needsSwitch) stringResource(R.string.report_playback_switch_on_action) else null,
                onAction = {
                    viewModel.turnOnReportButtons()
                    ArcNotice.makeText(context, R.string.report_playback_switch_on_done, Toast.LENGTH_SHORT).show()
                }
            )
        }
        ReportDialogKind.Bug -> ReportFormDialog(AppReportKind.Bug, send, viewModel::send, close)
        ReportDialogKind.Idea -> ReportFormDialog(AppReportKind.Idea, send, viewModel::send, close)
        ReportDialogKind.SentList -> MyReportsDialog(sentReports, checkEnabled, onOpenReport = { viewModel.markViewed(it.code) }, onClose = close)
        null -> Unit
    }

    CrashReportDialogs(crashViewModel)
    val crashAnswer by crashViewModel.answer.collectAsStateWithLifecycle()
    crashAnswer?.let { answer ->
        ReportHintDialog(
            title = stringResource(R.string.report_row_crash),
            message = stringResource(
                if (answer == CrashCheckAnswer.AndroidCannotTell) R.string.report_exit_cannot_tell else R.string.report_exit_none
            ),
            onClose = crashViewModel::close
        )
    }
}

@Composable
private fun ReportHintDialog(
    title: String,
    message: String,
    onClose: () -> Unit,
    actionText: String? = null,
    onAction: () -> Unit = {}
) {
    val primaryButton = remember { FocusRequester() }
    val hasAction = actionText != null
    LaunchedEffect(hasAction) {
        withFrameNanos { }
        runCatching { primaryButton.requestFocus() }
    }
    NuvioDialog(onDismiss = onClose, title = title, subtitle = message, solidWithoutBlur = true) {
        SettingsDialogActionRow {
            if (actionText != null) {
                SettingsDialogActionButton(
                    text = actionText,
                    onClick = onAction,
                    primary = true,
                    modifier = Modifier.focusRequester(primaryButton)
                )
            }
            SettingsDialogActionButton(
                text = stringResource(R.string.action_close),
                onClick = onClose,
                primary = !hasAction,
                modifier = if (hasAction) Modifier else Modifier.focusRequester(primaryButton)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReportFormDialog(
    kind: AppReportKind,
    send: ReportSendState,
    onSend: (AppReportChoices) -> Unit,
    onClose: () -> Unit
) {
    if (send.isFinished()) {
        ReportSentDialog(send.code.takeUnless { send.status == PlaybackIssueReportStatus.Saved }, send.followUrl, started = false, onClose = onClose)
        return
    }
    val firstStep = if (kind == AppReportKind.Bug) ReportFormStep.Where else ReportFormStep.Note
    var step by remember { mutableStateOf(firstStep) }
    var where by remember { mutableStateOf<ReportWhere?>(null) }
    var note by remember { mutableStateOf("") }
    val includeLog = kind == AppReportKind.Bug
    var noteOpen by remember { mutableStateOf(false) }
    val sending = send.status == PlaybackIssueReportStatus.Sending

    if (step == ReportFormStep.Note) {
        ReportNoteDialog(
            current = note,
            onSave = {
                note = it
                step = ReportFormStep.Ready
            },
            onDismiss = onClose
        )
        return
    }

    NuvioDialog(
        onDismiss = dismiss@{
            if (sending) return@dismiss
            if (step == ReportFormStep.Ready) step = firstStep else onClose()
        },
        title = "",
        width = 560.dp,
        usePlatformDefaultWidth = false,
        solidWithoutBlur = true
    ) {
        if (step == ReportFormStep.Where) {
            ReportWhereStep(
                selected = where,
                onPick = {
                    where = it
                    step = ReportFormStep.Ready
                    if (it == ReportWhere.Elsewhere && note.isBlank()) noteOpen = true
                }
            )
        } else {
            ReportEyebrow()
            ReadyToSendStep(
                playbackRowTitle = null,
                titleLabel = null,
                showLogRow = includeLog,
                logHint = stringResource(R.string.report_item_log_hint_app),
                note = note,
                noteHint = stringResource(
                    if (kind == AppReportKind.Bug) R.string.report_item_note_bug_hint else R.string.report_item_note_idea_hint
                ),
                focusNote = note.isBlank(),
                onOpenNote = { noteOpen = true },
                sending = sending,
                failed = send.status == PlaybackIssueReportStatus.Failed,
                error = send.error,
                onSend = {
                    onSend(AppReportChoices(kind, where?.key, note.takeIf { it.isNotBlank() }, includeLog))
                },
                onCancel = onClose
            )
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ColumnScope.ReportWhereStep(selected: ReportWhere?, onPick: (ReportWhere) -> Unit) {
    val places = ReportWhere.entries
    val focusPlace = selected ?: places.first()
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (places.indexOf(focusPlace) - 2).coerceAtLeast(0))
    val focusRow = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { focusRow.requestFocus() }
    }
    ReportHeading(stringResource(R.string.report_where_title))
    CompositionLocalProvider(LocalBringIntoViewSpec provides NuvioScrollDefaults.smoothScrollSpec) {
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs),
            contentPadding = PaddingValues(vertical = NuvioTheme.spacing.sm)
        ) {
            items(places, key = { it.key }) { place ->
                SettingsActionRow(
                    title = stringResource(place.label),
                    subtitle = null,
                    trailingIcon = null,
                    jumpAnchor = false,
                    onClick = { onPick(place) },
                    modifier = if (place == focusPlace) Modifier.focusRequester(focusRow) else Modifier
                )
            }
        }
    }
}
