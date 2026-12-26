@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.nuvio.tv.ui.screens.settings.streamchoice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.light.Card
import com.nuvio.tv.ui.light.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.streamrules.SourceKind
import com.nuvio.tv.core.streamrules.SourcePriority
import com.nuvio.tv.core.streamrules.SourcePriorityOrder
import com.nuvio.tv.core.streamrules.SourceWait
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionButton
import com.nuvio.tv.ui.screens.settings.SettingsDialogActionRow
import com.nuvio.tv.ui.screens.settings.settingsPickerRow
import com.nuvio.tv.ui.screens.settings.settingsPickerRowBorder
import com.nuvio.tv.ui.screens.settings.settingsPickerRowColors
import com.nuvio.tv.ui.screens.settings.settingsPickerText
import com.nuvio.tv.ui.theme.NuvioTheme

private data class PriorityRow(val id: String, val title: String, val subtitle: String)

/**
 * Source priority: every source on its own line, or one line per kind. OK picks a line up, up and down move it,
 * OK puts it down and Back puts it where it was. Each change is saved as it is made.
 */
@Composable
internal fun SourcePriorityDialog(
    sources: List<SourceLine>,
    saved: SourcePriority?,
    onSave: (SourcePriority?) -> Unit,
    onDismiss: () -> Unit
) {
    val available = sources.map { it.key }
    var byKind by remember { mutableStateOf(saved?.byKind == true) }
    var order by remember { mutableStateOf(SourcePriorityOrder.lines(saved, available)) }
    var kinds by remember { mutableStateOf(SourcePriorityOrder.kindLines(saved)) }
    var wait by remember { mutableStateOf(SourceWait.of(saved?.waitMs ?: 0L)) }
    var moving by remember { mutableStateOf<String?>(null) }
    var beforeMove by remember { mutableStateOf<List<String>>(emptyList()) }
    val requesters = remember { mutableStateMapOf<String, FocusRequester>() }
    val orderFocus = remember { FocusRequester() }

    fun persist() = onSave(SourcePriorityOrder.toSave(order, available, byKind, kinds, wait.ms))

    val kindSub = sources.associate { it.key to stringResource(it.key.kind.lineSubRes()) }
    val rows: List<PriorityRow> = if (byKind) {
        kinds.map { kind -> PriorityRow(kind.name, stringResource(kind.groupRes()), stringResource(kind.lineSubRes())) }
    } else {
        order.mapNotNull { key ->
            val line = sources.firstOrNull { it.key == key } ?: return@mapNotNull null
            PriorityRow("${key.kind}:${key.id}", line.label, kindSub[key].orEmpty())
        }
    }
    val ids = rows.map { it.id }

    fun moveBy(id: String, by: Int) {
        if (byKind) {
            val kind = SourceKind.valueOf(id)
            kinds = SourcePriorityOrder.moveItem(kinds, kind, by)
        } else {
            val key = order.firstOrNull { "${it.kind}:${it.id}" == id } ?: return
            order = SourcePriorityOrder.move(order, key, by)
        }
    }

    fun restore(previous: List<String>) {
        if (byKind) kinds = previous.map { SourceKind.valueOf(it) }
        else order = previous.mapNotNull { id -> order.firstOrNull { "${it.kind}:${it.id}" == id } }
    }

    LaunchedEffect(Unit) { runCatching { orderFocus.requestFocus() } }
    LaunchedEffect(moving, ids) {
        moving?.let { id -> runCatching { requesters[id]?.requestFocus() } }
    }
    NuvioDialog(
        onDismiss = {
            if (moving == null) {
                onDismiss()
            } else {
                restore(beforeMove)
                moving = null
            }
        },
        title = stringResource(R.string.source_priority_title),
        subtitle = stringResource(R.string.source_priority_sub),
        width = 600.dp,
        suppressFirstKeyUp = false
    ) {
        // The list gives way, so the rows and the button under it always fit in the dialog.
        Column(
            modifier = Modifier.weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
        ) {
            PriorityValueRow(
                title = stringResource(R.string.source_priority_order),
                value = stringResource(if (byKind) R.string.source_priority_by_kind else R.string.source_priority_each),
                onClick = {
                    byKind = !byKind
                    persist()
                },
                modifier = Modifier.focusRequester(orderFocus)
            )
            Column(
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
            ) {
                rows.forEachIndexed { index, row -> key(row.id) {
                    val requester = requesters.getOrPut(row.id) { FocusRequester() }
                    val isMoving = moving == row.id
                    PriorityLine(
                        position = index + 1,
                        row = row,
                        moving = isMoving,
                        otherMoving = moving != null && !isMoving,
                        onClick = {
                            if (isMoving) {
                                moving = null
                                persist()
                            } else if (moving == null) {
                                beforeMove = ids
                                moving = row.id
                            }
                        },
                        onMove = { by -> moveBy(row.id, by) },
                        modifier = Modifier.focusRequester(requester)
                    )
                } }
            }
            Text(
                text = stringResource(if (moving != null) R.string.source_priority_moving_hint else R.string.source_priority_move_hint),
                style = MaterialTheme.typography.bodySmall,
                color = NuvioTheme.colors.TextSecondary
            )
            PriorityValueRow(
                title = stringResource(R.string.source_priority_wait),
                value = stringResource(wait.labelRes()),
                onClick = {
                    wait = SourceWait.entries[(wait.ordinal + 1) % SourceWait.entries.size]
                    persist()
                }
            )
            SettingsDialogActionRow {
                SettingsDialogActionButton(
                    text = stringResource(R.string.source_priority_reset),
                    onClick = {
                        byKind = false
                        order = SourcePriorityOrder.today(available)
                        kinds = SourcePriorityOrder.kindLines(null)
                        wait = SourceWait.NEVER
                        onSave(null)
                    },
                    enabled = moving == null
                )
            }
        }
    }
}

@Composable
private fun PriorityValueRow(title: String, value: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }.settingsPickerRow(focused, false),
        colors = settingsPickerRowColors(false),
        border = settingsPickerRowBorder(),
        shape = CardDefaults.shape(RoundedCornerShape(10.dp)),
        scale = CardDefaults.scale(focusedScale = 1f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = NuvioTheme.spacing.lg, vertical = NuvioTheme.spacing.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = settingsPickerText(NuvioTheme.colors.TextPrimary, focused),
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.width(NuvioTheme.spacing.md))
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                color = settingsPickerText(NuvioTheme.colors.TextSecondary, focused),
                maxLines = 1,
                modifier = Modifier.widthIn(max = 220.dp)
            )
        }
    }
}

@Composable
private fun PriorityLine(
    position: Int,
    row: PriorityRow,
    moving: Boolean,
    otherMoving: Boolean,
    onClick: () -> Unit,
    onMove: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var focused by remember { mutableStateOf(false) }
    Card(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (!moving || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionUp -> { onMove(-1); true }
                    Key.DirectionDown -> { onMove(1); true }
                    Key.DirectionLeft, Key.DirectionRight -> true
                    else -> false
                }
            }
            .settingsPickerRow(focused, moving)
            .semantics { selected = moving },
        colors = settingsPickerRowColors(moving),
        border = settingsPickerRowBorder(),
        shape = CardDefaults.shape(RoundedCornerShape(10.dp)),
        scale = CardDefaults.scale(focusedScale = 1f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = NuvioTheme.spacing.lg, vertical = NuvioTheme.spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = position.toString(),
                style = MaterialTheme.typography.labelLarge,
                color = settingsPickerText(if (moving) NuvioTheme.colors.Secondary else NuvioTheme.colors.TextTertiary, focused),
                textAlign = TextAlign.Center,
                modifier = Modifier.width(24.dp)
            )
            Spacer(Modifier.width(NuvioTheme.spacing.md))
            Column(Modifier.weight(1f)) {
                Text(
                    text = row.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = settingsPickerText(NuvioTheme.colors.TextPrimary, focused),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (row.subtitle.isNotBlank()) {
                    Text(
                        text = row.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = settingsPickerText(NuvioTheme.colors.TextSecondary, focused),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (moving || (focused && !otherMoving)) {
                Spacer(Modifier.width(NuvioTheme.spacing.sm))
                Box {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        val tint = settingsPickerText(NuvioTheme.colors.TextSecondary, focused)
                        Icon(Icons.Default.KeyboardArrowUp, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}
