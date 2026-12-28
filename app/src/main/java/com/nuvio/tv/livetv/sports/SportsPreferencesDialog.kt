package com.nuvio.tv.livetv.sports

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.tv.livetv.ui.LiveText

@Composable
internal fun ChooseSportsDialog(viewModel: SportsViewModel, onTeams: (() -> Unit)? = null, calendarOptions: (@Composable () -> Unit)? = null, onClose: () -> Unit) {
    var geminiSetup by rememberSaveable { mutableStateOf(false) }
    if (geminiSetup) {
        SportsGeminiKeyDialog(viewModel.gemini.account, onClose)
        return
    }
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    SportsPreferencesDialog(settings.excludedSportsNodes, SportsCatalog.regionOf(settings),
        onRegion = { region -> viewModel.repo.updateSettings { it.copy(region = region) } },
        onToggle = { id -> viewModel.repo.updateSettings { current ->
            val excluded = current.excludedSportsNodes
            current.copy(excludedSportsNodes = if (id in excluded) excluded - id else excluded + id)
        } },
        discoverFixtures = settings.discoverGuideFixtures,
        onDiscoverFixtures = {
            if (!settings.discoverGuideFixtures && !viewModel.gemini.configured()) geminiSetup = true
            else viewModel.repo.updateSettings { it.copy(discoverGuideFixtures = !it.discoverGuideFixtures) }
        },
        geminiMatching = settings.backgroundGeminiMatching,
        onToggleGemini = {
            if (!settings.backgroundGeminiMatching && !viewModel.gemini.configured()) geminiSetup = true
            else viewModel.repo.updateSettings { it.copy(backgroundGeminiMatching = !it.backgroundGeminiMatching) }
        },
        onTeams = onTeams, onGemini = { geminiSetup = true }, calendarOptions = calendarOptions,
        onClose = { viewModel.repo.markSetUp(); onClose() })
}

@Composable
private fun SportsPreferencesDialog(excluded: Set<String>, region: String, onRegion: (String) -> Unit, onToggle: (String) -> Unit,
    discoverFixtures: Boolean, onDiscoverFixtures: () -> Unit,
    geminiMatching: Boolean, onToggleGemini: () -> Unit, onTeams: (() -> Unit)?, onGemini: () -> Unit,
    calendarOptions: (@Composable () -> Unit)?, onClose: () -> Unit) {
    var regionOpen by remember { mutableStateOf(false) }
    var parentId by remember { mutableStateOf<String?>(null) }
    val parent = parentId?.let(SportsTaxonomy.byId::get)
    fun back() { if (parent == null) onClose() else parentId = parent.parentId }
    BackHandler { back() }
    if (regionOpen) {
        SportsDialog(onDismiss = { regionOpen = false }, width = 760.dp) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LiveText("Sports and TV coverage region", size = 22.sp)
                SportsCatalog.regions.forEach { (code, label) ->
                    SportsPill(label, selected = region == code, onClick = { onRegion(code); regionOpen = false })
                }
                SportsPill("Back", onClick = { regionOpen = false })
            }
        }
        return
    }
    SportsDialog(onDismiss = { back() }, width = 760.dp) {
        val first = remember { FocusRequester() }
        LaunchedEffect(parentId) { first.requestFocus() }
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            LiveText(parent?.label ?: if (onTeams == null) "Sports filters & settings" else "Calendar sports", size = 22.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (parent == null && onTeams != null) {
                    SportsPill("★  Follow Teams & Leagues", Modifier.focusRequester(first), selected = true, onClick = onTeams)
                }
                SportsPill(if (parent == null) "Done" else "Back",
                    if (parent != null || onTeams == null) Modifier.focusRequester(first) else Modifier, onClick = { back() })
                if (parent == null) SportsPill("Region", onClick = { regionOpen = true })
                if (parent == null) SportsPill("AI provider and key", onClick = onGemini)
            }
            if (parent == null) {
                calendarOptions?.invoke()
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SportsPill("AI guide matching: " + if (geminiMatching) "On" else "Off", onClick = onToggleGemini)
                    SportsPill("Verify missing guide events: " + if (discoverFixtures) "On" else "Off", onClick = onDiscoverFixtures)
                }
                LiveText("Matching finds channels for known fixtures. Verification uses AI to check public schedules for live events listed only in your TV guide.", size = 12.sp, maxLines = 3)
                LiveText("Automatic checks for events you open or follow share 3 requests per hour and 8 per 24 hours. Including Ask AI, the device limit is 12 per hour and 40 per 24 hours. Provider charges may apply.", size = 12.sp, maxLines = 3)
            }
            LiveText("Visibility filters", size = 16.sp)
            LiveText("Switch off categories to hide events. These filters don’t add anything to My Sports.", size = 13.sp, maxLines = 2)
            if (parent != null && !SportsTaxonomy.enabled(parent.id, excluded))
                LiveText("This branch is switched off. Enable its parent to include these events.", size = 13.sp)
            LazyColumn(Modifier.heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(parent?.children ?: SportsTaxonomy.browseRoots, key = { it.id }) { node ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SportsPill(if (node.id in excluded) "Off" else "On", onClick = { onToggle(node.id) })
                        SportsPill(node.label + if (node.children.isNotEmpty()) "  ›" else "",
                            modifier = Modifier.weight(1f),
                            onClick = { if (node.children.isNotEmpty()) parentId = node.id else onToggle(node.id) })
                    }
                }
            }
        }
    }
}
