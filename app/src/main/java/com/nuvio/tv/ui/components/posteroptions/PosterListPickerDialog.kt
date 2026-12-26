package com.nuvio.tv.ui.components.posteroptions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.tracking.TrackingProviderId
import com.nuvio.tv.domain.model.LibraryListTab
import com.nuvio.tv.domain.model.localizedMembershipTitle
import com.nuvio.tv.domain.model.localizedTitle
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.PanelActionRow
import com.nuvio.tv.ui.components.PlayerPanelRow
import com.nuvio.tv.ui.screens.collection.requestFocusWhenReady
import com.nuvio.tv.ui.theme.NuvioTheme

/** The lists of one service; [providerId] null is the Arc library. */
internal data class ListPickerSource(
    val providerId: TrackingProviderId?,
    val tabs: List<LibraryListTab>
) {
    val key: String get() = providerId?.storageId ?: LOCAL_SOURCE_KEY

    fun heldTabs(membership: Map<String, Boolean>): List<LibraryListTab> =
        tabs.filter { tab -> membership[tab.key] == true }
}

/**
 * Groups [tabs] by service: the library source named by [preferredSourceId] first (null is the Arc library),
 * then the Arc library and the trackers in their usual order. Lists keep their order within a service.
 */
internal fun listPickerSources(tabs: List<LibraryListTab>, preferredSourceId: String?): List<ListPickerSource> {
    val grouped = tabs.groupBy { tab -> TrackingProviderId.fromStorage(tab.trackingProviderId) }
    val preferred = TrackingProviderId.fromStorage(preferredSourceId)
    val usual = listOf<TrackingProviderId?>(null) + TrackingProviderId.entries
    return (listOf(preferred) + usual.filter { it != preferred })
        .mapNotNull { id -> grouped[id]?.let { ListPickerSource(id, it) } }
}

/** The names of the lists holding the title, or the service's list count when none does. */
internal fun listPickerSourceSecondLine(
    source: ListPickerSource,
    membership: Map<String, Boolean>,
    listName: (LibraryListTab) -> String,
    listCount: (Int) -> String
): String {
    val held = source.heldTabs(membership)
    return if (held.isEmpty()) listCount(source.tabs.size) else held.joinToString(", ", transform = listName)
}

@Composable
private fun ListPickerSource.localizedName(): String = stringResource(
    when (providerId) {
        TrackingProviderId.TRAKT -> R.string.trakt_name
        TrackingProviderId.SIMKL -> R.string.simkl_name
        TrackingProviderId.MDBLIST -> R.string.mdblist_name
        TrackingProviderId.FLOPPY -> R.string.floppy_name
        TrackingProviderId.WETRAKR -> R.string.wetrakr_name
        null -> R.string.library_title
    }
)

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun PosterListPickerDialog(
    title: String,
    tabs: List<LibraryListTab>,
    membership: Map<String, Boolean>,
    isPending: Boolean,
    error: String?,
    onToggle: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    preferredSourceId: String? = null
) {
    val sources = remember(tabs, preferredSourceId) { listPickerSources(tabs, preferredSourceId) }
    val isSplit = sources.size > 1
    var shownKey by remember { mutableStateOf<String?>(null) }
    val shown = sources.firstOrNull { it.key == shownKey } ?: sources.firstOrNull()
    var returnToLists by remember { mutableStateOf(false) }
    val sourceRequesters = remember(sources) { sources.associate { it.key to FocusRequester() } }
    val firstListRequester = remember { FocusRequester() }
    val listsRequester = remember { FocusRequester() }
    val saveRequester = remember { FocusRequester() }

    NuvioDialog(
        onDismiss = onDismiss,
        title = title,
        subtitle = stringResource(R.string.detail_lists_subtitle),
        width = if (isSplit) 820.dp else 500.dp,
        usePlatformDefaultWidth = !isSplit
    ) {
        LaunchedEffect(isSplit, sources.isNotEmpty()) {
            if (sources.isNotEmpty()) {
                requestFocusWhenReady(
                    if (isSplit) sourceRequesters.getValue(sources.first().key) else firstListRequester
                )
            }
        }
        if (!error.isNullOrBlank()) {
            Text(
                text = error,
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFFFB6B6)
            )
        }

        val rowsAlpha = if (isPending) 0.6f else 1f
        if (isSplit && shown != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
                    .weight(1f, fill = false)
                    .alpha(rowsAlpha),
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
            ) {
                LazyColumn(
                    contentPadding = PaddingValues(vertical = NuvioTheme.spacing.sm),
                    modifier = Modifier
                        .width(240.dp)
                        .focusRestorer(sourceRequesters[shown.key] ?: FocusRequester.Default),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(sources, key = { it.key }) { source ->
                        SourceRow(
                            source = source,
                            membership = membership,
                            isShown = source.key == shown.key,
                            onFocused = {
                                shownKey = source.key
                                returnToLists = false
                            },
                            onClick = { listsRequester.requestFocus() },
                            focusRequester = sourceRequesters.getValue(source.key)
                        )
                    }
                }
                ListRows(
                    tabs = shown.tabs,
                    membership = membership,
                    isPending = isPending,
                    onToggle = onToggle,
                    firstListRequester = firstListRequester,
                    withService = false,
                    startRequester = sourceRequesters[shown.key] ?: FocusRequester.Default,
                    endRequester = saveRequester,
                    modifier = Modifier
                        .weight(1f)
                        .onFocusChanged { if (it.hasFocus) returnToLists = true }
                        .focusRequester(listsRequester)
                        .focusRestorer(firstListRequester)
                )
            }
        } else {
            ListRows(
                tabs = sources.firstOrNull()?.tabs.orEmpty(),
                membership = membership,
                isPending = isPending,
                onToggle = onToggle,
                firstListRequester = firstListRequester,
                withService = true,
                endRequester = saveRequester,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
                    .weight(1f, fill = false)
                    .alpha(rowsAlpha)
            )
        }

        PanelActionRow(
            label = if (isPending) stringResource(R.string.action_saving) else stringResource(R.string.action_save),
            onClick = onSave,
            enabled = !isPending,
            modifier = if (isSplit) {
                Modifier.focusProperties {
                    up = if (returnToLists) listsRequester else shown?.let { sourceRequesters[it.key] } ?: FocusRequester.Default
                }
            } else {
                Modifier
            },
            focusRequester = saveRequester
        )
    }
}

@Composable
private fun SourceRow(
    source: ListPickerSource,
    membership: Map<String, Boolean>,
    isShown: Boolean,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    focusRequester: FocusRequester
) {
    val heldCount = source.heldTabs(membership).size
    val names = source.tabs.associate { tab -> tab.key to tab.localizedTitle() }
    val countText = pluralStringResource(R.plurals.library_list_count, source.tabs.size, source.tabs.size)
    PlayerPanelRow(
        title = source.localizedName(),
        selected = isShown,
        showTick = false,
        titleEnd = if (heldCount > 0) "%d".format(heldCount) else null,
        subtitle = listPickerSourceSecondLine(source, membership, { names.getValue(it.key) }, { countText }),
        onClick = onClick,
        onFocused = onFocused,
        focusRequester = focusRequester,
        modifier = Modifier.semantics {
            role = Role.Tab
            selected = isShown
        }
    )
}

@Composable
private fun ListRows(
    tabs: List<LibraryListTab>,
    membership: Map<String, Boolean>,
    isPending: Boolean,
    onToggle: (String) -> Unit,
    firstListRequester: FocusRequester,
    withService: Boolean,
    startRequester: FocusRequester = FocusRequester.Default,
    endRequester: FocusRequester = FocusRequester.Default,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        contentPadding = PaddingValues(vertical = NuvioTheme.spacing.sm),
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        items(tabs, key = { it.key }) { tab ->
            val checked = membership[tab.key] == true
            PlayerPanelRow(
                title = if (withService) tab.localizedMembershipTitle() else tab.localizedTitle(),
                selected = checked,
                onClick = { if (!isPending) onToggle(tab.key) },
                modifier = Modifier.focusProperties {
                    start = startRequester
                    end = endRequester
                    if (tab.key == tabs.lastOrNull()?.key) down = endRequester
                }.semantics {
                    role = Role.Checkbox
                    toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
                },
                focusRequester = if (tab.key == tabs.firstOrNull()?.key) firstListRequester else null
            )
        }
    }
}

private const val LOCAL_SOURCE_KEY = "local"
