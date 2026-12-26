package com.nuvio.tv.ui.screens.player

import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.ui.components.NuvioScrollDefaults
import com.nuvio.tv.ui.screens.settings.SettingsActionRow
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionRow
import com.nuvio.tv.ui.theme.NuvioTheme

internal enum class ReportSyncOrder(val key: String, @StringRes val label: Int) {
    Early("sync_sound_early", R.string.report_sync_early),
    Late("sync_sound_late", R.string.report_sync_late),
    Drifts("sync_drifts", R.string.report_sync_drifts)
}

internal enum class ReportSyncGap(val key: String, @StringRes val label: Int) {
    Slight("sync_gap_slight", R.string.report_sync_slight),
    Half("sync_gap_half_second", R.string.report_sync_half),
    Second("sync_gap_second_or_more", R.string.report_sync_second)
}

internal enum class ReportSyncScope(val key: String, @StringRes val label: Int) {
    OneTitle("sync_one_title", R.string.report_sync_one_title),
    Everything("sync_everything", R.string.report_sync_everything)
}

/** How the sound was out of sync, as the viewer heard it. Null is "Not sure", which nothing is sent for. */
internal data class ReportSyncAnswers(
    val order: ReportSyncOrder? = null,
    val gap: ReportSyncGap? = null,
    val scope: ReportSyncScope? = null
) {
    fun keys(): List<String> = listOfNotNull(order?.key, gap?.key, scope?.key)
}

/** The answer after [current]: "Not sure" first, then each in turn, then "Not sure" again. */
internal fun <T : Enum<T>> nextAnswer(answers: List<T>, current: T?): T? =
    if (current == null) answers.first() else answers.getOrNull(current.ordinal + 1)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ColumnScope.HowOutOfSyncStep(
    answers: ReportSyncAnswers,
    onChange: (ReportSyncAnswers) -> Unit,
    focusNext: Boolean,
    onNext: () -> Unit
) {
    val firstRow = remember { FocusRequester() }
    val nextButton = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { (if (focusNext) nextButton else firstRow).requestFocus() }
    }
    ReportHeading(stringResource(R.string.report_sync_title), stringResource(R.string.report_sync_hint))
    CompositionLocalProvider(LocalBringIntoViewSpec provides NuvioScrollDefaults.smoothScrollSpec) {
        LazyColumn(
            modifier = Modifier.weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs),
            contentPadding = PaddingValues(vertical = NuvioTheme.spacing.sm)
        ) {
            item(key = "order") {
                SyncRow(R.string.report_sync_comes, answers.order?.label, Modifier.focusRequester(firstRow)) {
                    onChange(answers.copy(order = nextAnswer(ReportSyncOrder.entries, answers.order)))
                }
            }
            item(key = "gap") {
                SyncRow(R.string.report_sync_gap, answers.gap?.label) {
                    onChange(answers.copy(gap = nextAnswer(ReportSyncGap.entries, answers.gap)))
                }
            }
            item(key = "scope") {
                SyncRow(R.string.report_sync_with, answers.scope?.label) {
                    onChange(answers.copy(scope = nextAnswer(ReportSyncScope.entries, answers.scope)))
                }
            }
        }
    }
    SettingsDialogActionRow {
        SettingsDialogActionButton(
            text = stringResource(R.string.report_next),
            onClick = onNext,
            primary = true,
            modifier = Modifier.focusRequester(nextButton)
        )
    }
}

@Composable
private fun SyncRow(@StringRes title: Int, @StringRes answer: Int?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    SettingsActionRow(
        title = stringResource(title),
        subtitle = null,
        value = stringResource(answer ?: R.string.report_sync_not_sure),
        trailingIcon = null,
        jumpAnchor = false,
        onClick = onClick,
        modifier = modifier
    )
}
