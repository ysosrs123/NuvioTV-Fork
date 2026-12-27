package com.nuvio.tv.ui.screens.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Insights
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.tv.material3.Text
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.addon.QrCodeOverlay

internal enum class UsenetSettingsSection(
    @param:StringRes val title: Int,
    @param:StringRes val description: Int,
    val icon: ImageVector
) {
    PROVIDERS(R.string.usenet_section_providers, R.string.usenet_section_none, Icons.Default.Dns),
    INDEXERS(R.string.usenet_section_indexers, R.string.usenet_section_none, Icons.Default.Search),
    SEARCH(R.string.usenet_section_search, R.string.usenet_section_search_desc, Icons.Default.FilterList),
    PLAYBACK(R.string.usenet_section_playback, R.string.usenet_section_playback_desc, Icons.Default.Tune),
    DIAGNOSTICS(R.string.usenet_section_diagnostics, R.string.usenet_section_diagnostics_desc, Icons.Default.Insights)
}

private const val ENTRY_FOCUS_FRAMES = 10

internal fun toggledUsenetSections(open: List<String>, section: UsenetSettingsSection): List<String> =
    if (section.name in open) open - section.name else open + section.name

@OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)
@Composable
internal fun UsenetSettingsContent(
    initialFocusRequester: FocusRequester,
    viewModel: AdvancedSettingsViewModel = hiltViewModel(),
    sourcesViewModel: UsenetSourcesViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val sources by sourcesViewModel.uiState.collectAsStateWithLifecycle()
    val indexerStatuses by sourcesViewModel.indexerStatuses.collectAsStateWithLifecycle()
    val stats by sourcesViewModel.stats.collectAsStateWithLifecycle()
    val phoneSetup by sourcesViewModel.phoneSetup.collectAsStateWithLifecycle()
    val providerTune by sourcesViewModel.providerTune.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    // Away from the screen nobody reads the QR code or watches a measurement: the phone page stops
    // listening and a running measurement stops downloading.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        sourcesViewModel.stopPhoneSetup()
        sourcesViewModel.stopTune()
    }
    // Opens what still has to be set up; everything else starts closed.
    // A new state once the sources are read (and per profile), so the toggle is tied to the state in use:
    // a toggle kept from before the read would change the old one and no section would open.
    val expandedState = rememberSaveable(sources.profileId, sources.loaded) {
        mutableStateOf(buildList {
            if (sources.loaded && sources.configuration.providers.isEmpty()) add(UsenetSettingsSection.PROVIDERS.name)
            if (sources.loaded && sources.configuration.indexers.isEmpty()) add(UsenetSettingsSection.INDEXERS.name)
        })
    }
    var expandedNames by expandedState
    val expanded = remember(expandedNames) {
        UsenetSettingsSection.entries.filterTo(mutableSetOf()) { it.name in expandedNames }
    }
    val toggle = remember(expandedState) {
        { section: UsenetSettingsSection -> expandedState.value = toggledUsenetSections(expandedState.value, section) }
    }
    // Rows appear only once the sources are read, so the first row is where focus lands. Until then a
    // holder keeps the page's entry focus and hands it on.
    val ready = sources.loaded || sources.error
    var entryPending by remember { mutableStateOf(false) }
    LaunchedEffect(ready) {
        if (!ready || !entryPending) return@LaunchedEffect
        entryPending = false
        repeat(ENTRY_FOCUS_FRAMES) {
            withFrameNanos { }
            if (runCatching { initialFocusRequester.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
    // A search result may point at a row inside a closed section: open them all so it can take focus.
    val jumpId = LocalSettingsJump.current?.target
        ?.takeIf { it.entry.integration == IntegrationSettingsSection.Usenet }?.id
    LaunchedEffect(jumpId, sources.loaded) {
        if (jumpId != null) expandedNames = UsenetSettingsSection.entries.map { it.name }
    }
    // Walks the list only once the rows are there to walk through.
    if (ready) SettingsJumpScroll(listState, SettingsCategory.INTEGRATION)

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "header") {
                SettingsDetailHeader(
                    title = stringResource(R.string.usenet_title),
                    subtitle = stringResource(R.string.settings_usenet_subtitle)
                )
            }
            if (!ready) {
                item(key = "usenet_loading") {
                    SettingsEntryHolder(initialFocusRequester) { entryPending = it }
                }
                return@LazyColumn
            }
            item(key = "usenet_sources") {
                key(sources.profileId) {
                    if (sources.loaded) UsenetSourcesCard(sources.configuration,
                        update = { sourcesViewModel.update(it, sources.profileId) },
                        testIndexer = sourcesViewModel::test,
                        testProvider = sourcesViewModel::testProvider,
                        tuneProvider = sourcesViewModel::openTune,
                        setUpFromPhone = sourcesViewModel::startPhoneSetup,
                        phoneSetupOpen = phoneSetup != null,
                        indexerStatuses = indexerStatuses,
                        globalSearchAgent = uiState.usenet.searchAgent,
                        globalDownloadAgent = uiState.usenet.downloadAgent,
                        initialFocusRequester = initialFocusRequester,
                        expanded = expanded,
                        onToggleSection = toggle)
                    if (sources.unreadable) {
                        SettingsNote(stringResource(R.string.usenet_sources_unreadable), tone = SettingsNoteTone.Warning)
                    }
                    if (sources.error) {
                        SettingsNote(stringResource(R.string.usenet_sources_save_error), tone = SettingsNoteTone.Danger)
                    }
                    providerTune?.let { tune ->
                        ProviderTuneDialog(tune, sources.configuration.providers.find { it.id == tune.providerId },
                            onStart = sourcesViewModel::startTune, onStop = sourcesViewModel::stopTune,
                            onApply = sourcesViewModel::applyTune, onDismiss = sourcesViewModel::closeTune)
                    }
                }
            }
            // Its own lazy item, like each section of the playback settings: an open section is
            // composed and measured apart from the sources above it.
            if (sources.loaded) item(key = "usenet_search") {
                key(sources.profileId) {
                    UsenetSourcesCard(sources.configuration,
                        update = { sourcesViewModel.update(it, sources.profileId) },
                        testIndexer = sourcesViewModel::test,
                        testProvider = sourcesViewModel::testProvider,
                        setUpFromPhone = sourcesViewModel::startPhoneSetup,
                        phoneSetupOpen = phoneSetup != null,
                        initialFocusRequester = initialFocusRequester,
                        expanded = expanded,
                        onToggleSection = toggle,
                        part = UsenetSourcesPart.SEARCH)
                }
            }
            item(key = "usenet_settings") {
                UsenetSettingsCard(
                    configuration = uiState.usenet,
                    update = { viewModel.onEvent(AdvancedSettingsEvent.SetUsenet(it)) },
                    expanded = UsenetSettingsSection.PLAYBACK in expanded,
                    onToggle = { toggle(UsenetSettingsSection.PLAYBACK) },
                    initialFocusRequester = if (sources.loaded) null else initialFocusRequester
                )
            }
            item(key = "usenet_diagnostics") {
                // Only the header: the reports stay separate lazy items so the remote can reach each one.
                val open = UsenetSettingsSection.DIAGNOSTICS in expanded
                val section = UsenetSettingsSection.DIAGNOSTICS
                val openOrClosed = stringResource(if (open) R.string.layout_open else R.string.layout_closed)
                SettingsGroupCard {
                    SettingsActionRow(
                        title = stringResource(section.title),
                        subtitle = stringResource(section.description),
                        onClick = { toggle(section) },
                        modifier = Modifier.semantics { stateDescription = openOrClosed },
                        leadingIcon = section.icon,
                        trailingIcon = if (open) Icons.Default.ExpandMore else Icons.AutoMirrored.Filled.KeyboardArrowRight
                    )
                }
            }
            if (UsenetSettingsSection.DIAGNOSTICS in expanded) {
                usenetDiagnosticsCardItems()
                usenetStatsCardItems(sources.configuration.indexers, sources.configuration.providers, stats,
                    onPeriod = sourcesViewModel::setStatsPeriod,
                    onContent = sourcesViewModel::setStatsContent,
                    onReset = sourcesViewModel::resetStats)
            }
        }
        SettingsVerticalScrollIndicators(state = listState)
        phoneSetup?.let { setup ->
            QrCodeOverlay(
                qrBitmap = setup.qrCode,
                serverUrl = setup.url,
                instruction = stringResource(R.string.usenet_phone_qr_instruction),
                onClose = sourcesViewModel::stopPhoneSetup,
                code = setup.code,
                status = setup.lastSaved?.let { stringResource(R.string.usenet_phone_saved_on_tv, it) }
            )
        }
    }
}

@Composable
internal fun UsenetSettingsSection(
    section: UsenetSettingsSection,
    expanded: Set<UsenetSettingsSection>,
    onToggle: (UsenetSettingsSection) -> Unit,
    description: String = stringResource(section.description),
    focusRequester: FocusRequester? = null,
    content: @Composable ColumnScope.() -> Unit
) = SettingsCollapsibleSection(
    title = stringResource(section.title),
    description = description,
    icon = section.icon,
    expanded = section in expanded,
    onToggle = { onToggle(section) },
    focusRequester = focusRequester,
    content = content
)
