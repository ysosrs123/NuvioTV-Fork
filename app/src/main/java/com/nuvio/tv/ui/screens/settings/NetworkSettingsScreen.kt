@file:OptIn(ExperimentalTvMaterial3Api::class)


package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.core.build.IssueReports
import com.nuvio.tv.core.network.StreamSweepEngine
import com.nuvio.tv.core.network.NetworkConnectionKind
import com.nuvio.tv.core.network.NetworkTransport
import com.nuvio.tv.core.network.networkConnectionKind
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.util.keepLtr

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import com.nuvio.tv.ui.components.FocusMarqueeText
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.runtime.withFrameNanos
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SignalWifiOff
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.getSystemService
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.data.local.Dv7HandlingMode
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.domain.model.ExperienceMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
private interface ClearCwCacheEntryPoint {
    fun cwEnrichmentCache(): com.nuvio.tv.data.local.ContinueWatchingEnrichmentCache
    fun profileManager(): com.nuvio.tv.core.profile.ProfileManager
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
private interface ClearImageCacheEntryPoint {
    fun catalogRepository(): com.nuvio.tv.domain.repository.CatalogRepository
    fun homeRefreshSignal(): com.nuvio.tv.core.util.HomeRefreshSignal
    fun okHttpClient(): okhttp3.OkHttpClient

    @javax.inject.Named("validated")
    fun validatedOkHttpClient(): okhttp3.OkHttpClient
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
private interface ProfileManagerEntryPoint {
    fun profileManager(): com.nuvio.tv.core.profile.ProfileManager
}


private fun getConnectionType(context: android.content.Context): NetworkConnectionKind {
    val cm = context.getSystemService<ConnectivityManager>() ?: return NetworkConnectionKind.Offline
    return runCatching {
        val active = cm.activeNetwork
        val activeCaps = active?.let { cm.getNetworkCapabilities(it) }
        if (active == null || activeCaps == null) {
            NetworkConnectionKind.Offline
        } else {
            networkConnectionKind(activeCaps.toTransportSet()) {
                @Suppress("DEPRECATION")
                cm.allNetworks
                    .filter { it != active }
                    .mapNotNull { cm.getNetworkCapabilities(it) }
                    .filter { it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }
                    .map { it.toTransportSet() }
            }
        }
    }.getOrDefault(NetworkConnectionKind.Offline)
}

private fun NetworkCapabilities.toTransportSet(): Set<NetworkTransport> {
    return buildSet {
        if (hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) add(NetworkTransport.Wifi)
        if (hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) add(NetworkTransport.Ethernet)
        if (hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) add(NetworkTransport.Cellular)
        if (hasTransport(NetworkCapabilities.TRANSPORT_VPN)) add(NetworkTransport.Vpn)
    }
}

@Composable
private fun ConnectionStatusBadge(type: NetworkConnectionKind) {
    val (icon, label, color) = when (type) {
        NetworkConnectionKind.Wifi -> Triple(Icons.Default.Wifi, stringResource(R.string.network_connection_wifi), NuvioTheme.colors.Success)
        NetworkConnectionKind.Ethernet -> Triple(Icons.Default.Wifi, stringResource(R.string.network_connection_ethernet), NuvioTheme.colors.Success)
        NetworkConnectionKind.Offline -> Triple(Icons.Default.SignalWifiOff, stringResource(R.string.network_connection_offline), NuvioTheme.colors.Error)
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = NuvioTheme.spacing.md, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(NuvioTheme.spacing.lg),
            tint = color
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = color
        )
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun AdvancedSettingsContent(
    initialFocusRequester: FocusRequester? = null,
    viewModel: AdvancedSettingsViewModel = hiltViewModel(),
    experienceModeViewModel: ExperienceModeSettingsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // The diagnostics card names a Dolby Vision decoder; walk the codec list once, away from the main thread.
    LaunchedEffect(Unit) { withContext(Dispatchers.Default) { warmDvDecoderLookup() } }
    var connectionType by remember { mutableStateOf(getConnectionType(context)) }
    val generalDiagnostic = remember { GeneralDiagnosticState() }
    val networkMonitor = remember(context) { com.nuvio.tv.core.network.DiagnosticNetworkMonitor(context) }
    val networkRevision by networkMonitor.tracker.changes.collectAsStateWithLifecycle()
    DisposableEffect(networkMonitor) {
        networkMonitor.start()
        onDispose { networkMonitor.close(); generalDiagnostic.cancel() }
    }


    val scope = rememberCoroutineScope()

    // DV Diagnostics: reuse the playback settings store for the conversion-mode
    // override and the last-playback diagnostics card.
    val playbackVm: PlaybackSettingsViewModel = hiltViewModel()
    val dvPlayerSettings by playbackVm.playerSettings.collectAsStateWithLifecycle(
        initialValue = com.nuvio.tv.data.local.PlayerSettings()
    )
    val releaseDecoderOnBackground by playbackVm.releaseDecoderOnBackground.collectAsStateWithLifecycle(initialValue = false)
    val zeroDoviLevel5 by playbackVm.zeroDoviLevel5.collectAsStateWithLifecycle(initialValue = false)
    var playbackDialog by remember { mutableStateOf<PlaybackDialog?>(null) }
    val onPlaybackUpdate: PlaybackSettingsUpdate = remember(playbackVm, scope) { { block -> scope.launch { playbackVm.block() } } }
    PlaybackFixesDialogs(playbackDialog, dvPlayerSettings, onPlaybackUpdate) { playbackDialog = null }
    val dvDiagnostics by playbackVm.lastPlaybackDiagnostics.collectAsStateWithLifecycle(
        initialValue = com.nuvio.tv.core.player.LastPlaybackDiagnostics.EMPTY
    )

    val latestAssessmentInputs by androidx.compose.runtime.rememberUpdatedState(
        com.nuvio.tv.core.assessment.AssessmentInputs.capture(dvPlayerSettings, dvDiagnostics))
    val lastStreamUrl = dvDiagnostics.streamUrl
    val lastHeadersJson = dvDiagnostics.headersJson
    val streamDiagnostic = remember(lastStreamUrl, lastHeadersJson, dvDiagnostics.timestampMs) { StreamDiagnosticState() }
    DisposableEffect(streamDiagnostic) { onDispose { streamDiagnostic.cancel() } }

    val lastHeadersMap = remember(lastHeadersJson) {
        if (!lastHeadersJson.isNullOrBlank()) {
            runCatching {
                val json = org.json.JSONObject(lastHeadersJson)
                val map = mutableMapOf<String, String>()
                val keys = json.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    map[key] = json.getString(key)
                }
                map
            }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }
    }

    val estimatedBitrate by remember(lastStreamUrl, lastHeadersJson, dvDiagnostics.durationMs, dvDiagnostics.videoBitrate) {
        mutableStateOf(dvDiagnostics.videoBitrate.takeIf { it > 0 }?.toLong())
    }

    fun routeLabel(label: String): String = if (networkMonitor.token()?.routeFactsKnown == false)
        label + " · " + context.getString(R.string.diagnostic_route_partial) else label

    fun runStreamDiagnostics(mode: StreamDiagnosticMode) {
        val url = lastStreamUrl ?: return
        val networkLabel = routeLabel(context.getString(when (getConnectionType(context)) {
            NetworkConnectionKind.Wifi -> R.string.network_connection_wifi
            NetworkConnectionKind.Ethernet -> R.string.network_connection_ethernet
            NetworkConnectionKind.Offline -> R.string.network_connection_offline
        }))
        streamDiagnostic.start(scope, context, mode, url, lastHeadersMap + playbackVm.serverAuthHeaders(url), estimatedBitrate,
            networkIdentity = { networkMonitor.token() }, networkLabel = networkLabel, durationMs = dvDiagnostics.durationMs,
            playback = com.nuvio.tv.ui.screens.player.NuvioExoPlayerPerformanceHelper.downloadWindow(dvPlayerSettings, context))
    }

    fun runSpeedTest() {
        connectionType = getConnectionType(context)
        val label = context.getString(when (connectionType) {
            NetworkConnectionKind.Wifi -> R.string.network_connection_wifi
            NetworkConnectionKind.Ethernet -> R.string.network_connection_ethernet
            NetworkConnectionKind.Offline -> R.string.network_connection_offline
        })
        generalDiagnostic.start(scope, context, { networkMonitor.token() }, routeLabel(label))
    }

    // Device assessment state lives at screen level so scrolling result
    // cards out of composition can't destroy them (lazy items are disposed;
    // the screen composable is not), and a mid-run scroll can't cancel the
    // sweep (the run launches on this screen's scope).
    val activeProfileId by remember(context) {
        dagger.hilt.android.EntryPointAccessors.fromApplication(
            context.applicationContext, ProfileManagerEntryPoint::class.java
        ).profileManager().activeProfileId
    }.collectAsStateWithLifecycle()
    val assessmentState = remember(activeProfileId) { DeviceAssessmentState() }
    DisposableEffect(assessmentState) { onDispose { assessmentState.cancel() } }
    LaunchedEffect(networkRevision, assessmentState, streamDiagnostic) {
        connectionType = getConnectionType(context)
        val token = networkMonitor.token()
        generalDiagnostic.invalidateNetwork(context, token)
        streamDiagnostic.invalidateNetwork(context, token)
        assessmentState.invalidateNetwork(context)
    }

    LaunchedEffect(dvPlayerSettings, dvDiagnostics, assessmentState, assessmentState.applying) {
        assessmentState.invalidateInputs(context)
    }

    val networkListState = rememberLazyListState()
    SettingsJumpScroll(networkListState, SettingsCategory.ADVANCED)

    // The same treatment for the device-assessment results card. It grows the
    // same way and overflows the same way - it just never had the effect,
    // because deviceAssessmentItems contributes item() blocks to THIS
    // screen's LazyColumn and has no list state of its own to scroll. Keyed
    // on the row count and on the note count, so a row that resolves to
    // "Rate-limited" or "Skipped" (no number, so it never counts as
    // completed) still triggers a re-measure.
    LaunchedEffect(
        assessmentState.passRows.size,
        assessmentState.passRows.count { it.second != null },
        assessmentState.passNotes.size,
        assessmentState.running
    ) {
        if (assessmentState.passRows.isEmpty()) return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        val card = networkListState.layoutInfo.visibleItemsInfo
            .find { it.key == "assessment_passes" } ?: return@LaunchedEffect
        val overflow = (card.offset + card.size) - networkListState.layoutInfo.viewportEndOffset
        if (overflow > 0) {
            networkListState.animateScrollBy(overflow.toFloat() + 16f)
        }
    }

    // Keep the growing stream-test results card in view: each completed pass adds
    // a row and the card can extend past the bottom of the screen. When that
    // happens, scroll by exactly the overflow so the newest rows stay visible.
    // If the card is not on screen (the user scrolled elsewhere), do nothing.
    // streamDiagnostic.notes.size is part of the key for the same reason it is on the
    // assessment effect: a row that resolves to a note never gains a number,
    // so it never changes streamCompletedPasses, and without this the card
    // would not re-measure after such a row.
    val streamCompletedPasses = streamDiagnostic.rows.count { it.second != null }
    LaunchedEffect(
        streamDiagnostic.rows.size, streamCompletedPasses, streamDiagnostic.notes.size, streamDiagnostic.verdict
    ) {
        if (streamDiagnostic.rows.isEmpty()) return@LaunchedEffect
        // Let the newly added row be measured before reading layout info.
        withFrameNanos { }
        withFrameNanos { }
        val resultsItem = networkListState.layoutInfo.visibleItemsInfo
            .find { it.key == "stream_speed_results" } ?: return@LaunchedEffect
        val overflow = (resultsItem.offset + resultsItem.size) -
            networkListState.layoutInfo.viewportEndOffset
        if (overflow > 0) {
            networkListState.animateScrollBy(overflow.toFloat() + 16f)
        }
    }
    var showExperienceModeConfirmation by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxSize()) {
    LazyColumn(
        state = networkListState,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                SettingsDetailHeader(
                    modifier = Modifier.weight(1f),
                    title = stringResource(R.string.settings_advanced),
                    subtitle = stringResource(R.string.settings_advanced_subtitle)
                )
                AnimatedVisibility(
                    visible = generalDiagnostic.status != NetworkTestState.Idle,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    ConnectionStatusBadge(type = connectionType)
                }
            }
        }

        item(key = "dns_settings") {
            DnsSettingsGroup(initialFocusRequester = initialFocusRequester)
        }

        item(key = "performance_settings") {
            SettingsGroupCard(
                modifier = Modifier.fillMaxWidth(),
                title = stringResource(R.string.advanced_section_performance)
            ) {
                SettingsToggleRow(
                    title = stringResource(R.string.advanced_fast_horizontal_navigation),
                    subtitle = stringResource(R.string.advanced_fast_horizontal_navigation_subtitle),
                    checked = uiState.fastHorizontalNavigationEnabled,
                    onToggle = {
                        viewModel.onEvent(
                            AdvancedSettingsEvent.SetFastHorizontalNavigationEnabled(
                                !uiState.fastHorizontalNavigationEnabled
                            )
                        )
                    }
                )
                SettingsToggleRow(
                    title = stringResource(R.string.advanced_nuvio_focus_scroll),
                    subtitle = stringResource(R.string.advanced_nuvio_focus_scroll_subtitle),
                    checked = uiState.smoothBringIntoViewEnabled,
                    onToggle = {
                        viewModel.onEvent(
                            AdvancedSettingsEvent.SetSmoothBringIntoViewEnabled(
                                !uiState.smoothBringIntoViewEnabled
                            )
                        )
                    }
                )
                SettingsToggleRow(
                    title = stringResource(R.string.advanced_quiet_for_launchers),
                    subtitle = stringResource(R.string.advanced_quiet_for_launchers_subtitle),
                    checked = uiState.quietForLaunchersEnabled,
                    onToggle = {
                        viewModel.onEvent(
                            AdvancedSettingsEvent.SetQuietForLaunchersEnabled(!uiState.quietForLaunchersEnabled)
                        )
                    }
                )
                SettingsToggleRow(
                    title = "Add-on health indicators",
                    subtitle = "Show OK/Slow/Down status on add-ons and resolvers. Passive - no background scanning.",
                    checked = uiState.addonHealthEnabled,
                    onToggle = {
                        viewModel.onEvent(
                            AdvancedSettingsEvent.SetAddonHealthEnabled(
                                !uiState.addonHealthEnabled
                            )
                        )
                    }
                )
            }
        }

        item(key = "startup_settings") {
            SettingsGroupCard(
                modifier = Modifier.fillMaxWidth(),
                title = stringResource(R.string.advanced_section_startup)
            ) {
                val profileManager = remember {
                    dagger.hilt.android.EntryPointAccessors.fromApplication(
                        context.applicationContext,
                        ProfileManagerEntryPoint::class.java
                    ).profileManager()
                }
                val rememberLastProfileEnabled by profileManager.rememberLastProfileEnabled.collectAsState()
                SettingsToggleRow(
                    title = stringResource(R.string.advanced_remember_last_profile),
                    subtitle = stringResource(R.string.advanced_remember_last_profile_subtitle),
                    checked = rememberLastProfileEnabled,
                    onToggle = {
                        scope.launch {
                            profileManager.setRememberLastProfileEnabled(!rememberLastProfileEnabled)
                        }
                    }
                )

                val confirmExitEnabled by profileManager.confirmExitEnabled.collectAsState()
                SettingsToggleRow(
                    title = stringResource(R.string.advanced_confirm_exit),
                    subtitle = stringResource(R.string.advanced_confirm_exit_subtitle),
                    checked = confirmExitEnabled,
                    onToggle = {
                        scope.launch {
                            profileManager.setConfirmExitEnabled(!confirmExitEnabled)
                        }
                    }
                )
            }
        }

        if (IssueReports.available) item(key = "playback_issue_reports") {
            SettingsGroupCard(
                modifier = Modifier.fillMaxWidth(),
                title = stringResource(R.string.advanced_section_diagnostics)
            ) {
                SettingsToggleRow(
                    title = stringResource(R.string.advanced_playback_issue_reports),
                    subtitle = stringResource(R.string.advanced_playback_issue_reports_subtitle),
                    checked = uiState.playbackIssueReportsEnabled,
                    onToggle = {
                        viewModel.onEvent(
                            AdvancedSettingsEvent.SetPlaybackIssueReportsEnabled(
                                !uiState.playbackIssueReportsEnabled
                            )
                        )
                    }
                )
                // Fork: upstream's stats-HUD toggle is not offered; the fork's own HUD ('i') is the stats surface.
            }
        }

        item(key = "device_ui_diagnostics") {
            UiDiagnosticsSettingsRow()
        }

        item(key = "network_tests") {
            SettingsGroupCard(
                modifier = Modifier.fillMaxWidth(),
                title = stringResource(R.string.advanced_section_network_tests)
            ) {
                val isRunning = generalDiagnostic.status == NetworkTestState.TestingLatency ||
                        generalDiagnostic.status == NetworkTestState.TestingDownload
                SettingsActionRow(
                    title = stringResource(
                        if (isRunning) R.string.action_cancel
                        else R.string.network_speed_test_run
                    ),
                    subtitle = stringResource(R.string.network_bounded_test_subtitle),
                    value = if (isRunning) stringResource(
                        when (generalDiagnostic.status) {
                            NetworkTestState.TestingLatency -> R.string.network_testing_http
                            else -> R.string.network_testing_download
                        }
                    ) else null,
                    onClick = { if (isRunning) generalDiagnostic.cancel() else runSpeedTest() }
                )
                val isStreamRunning = streamDiagnostic.run.running
                val hasStream = !lastStreamUrl.isNullOrBlank()
                // A link served from this device, such as a built-in Usenet
                // session, closes with its playback: there is no server to test.
                val localStream = com.nuvio.tv.core.usenet.BuiltInUsenet.available && hasStream &&
                    android.net.Uri.parse(lastStreamUrl).host in
                    setOf("127.0.0.1", "localhost", "::1", "[::1]")
                SettingsActionRow(
                    title = stringResource(
                        if (isStreamRunning && streamDiagnostic.mode == StreamDiagnosticMode.QUICK) R.string.action_cancel
                        else R.string.stream_diagnostic_quick
                    ),
                    subtitle = when {
                        localStream -> stringResource(R.string.stream_test_local_stream)
                        hasStream -> null
                        else -> stringResource(R.string.stream_test_no_stream)
                    },
                    subtitleContent = if (hasStream && !localStream) {
                        { focused, contentAlpha ->
                            val lineStyle = MaterialTheme.typography.bodySmall
                            val lineColor = settingsRowText(NuvioTheme.colors.TextSecondary.copy(alpha = contentAlpha), focused, secondary = true)
                            Text(
                                text = stringResource(R.string.stream_test_server_label, lastStreamUrl.let { android.net.Uri.parse(it).host } ?: stringResource(R.string.stream_quality_unknown)),
                                style = lineStyle,
                                color = lineColor
                            )
                            Text(text = stringResource(R.string.stream_diagnostic_quick_limits),
                                style = lineStyle, color = lineColor)
                            streamDiagnostic.endpoint?.let { servingHost ->
                                Text(
                                    text = stringResource(R.string.stream_test_baseline_host_label, servingHost),
                                    style = lineStyle,
                                    color = lineColor
                                )
                            }
                            dvDiagnostics.filename?.let { name ->
                                // Long remux filenames marquee-scroll while the card is
                                // focused instead of ellipsising, at Compose's default 30.dp/s
                                // (slower than the app-wide 45) so dense release names stay
                                // readable.
                                FocusMarqueeText(
                                    text = stringResource(R.string.stream_test_file_label, name),
                                    focused = focused,
                                    style = lineStyle,
                                    color = lineColor,
                                    velocity = 30.dp
                                )
                            }
                            if (isStreamRunning) {
                                Text(
                                    text = stringResource(R.string.stream_test_btn_measuring_dyn, streamDiagnostic.status),
                                    style = lineStyle,
                                    color = lineColor
                                )
                            }
                        }
                    } else null,
                    enabled = hasStream && !localStream && (!isStreamRunning || streamDiagnostic.mode == StreamDiagnosticMode.QUICK),
                    onClick = {
                        if (isStreamRunning) streamDiagnostic.cancel()
                        else runStreamDiagnostics(StreamDiagnosticMode.QUICK)
                    }
                )
                SettingsActionRow(
                    title = stringResource(if (isStreamRunning && streamDiagnostic.mode == StreamDiagnosticMode.ADVANCED)
                        R.string.action_cancel else R.string.stream_diagnostic_advanced),
                    subtitle = stringResource(R.string.diagnostic_comparison_limits) +
                        if (dvPlayerSettings.autoSpeedupEnabled) "\n" + stringResource(R.string.diagnostic_comparison_auto_speedup) else "",
                    subtitleMaxLines = 6,
                    enabled = hasStream && !localStream && (!isStreamRunning || streamDiagnostic.mode == StreamDiagnosticMode.ADVANCED),
                    onClick = {
                        if (isStreamRunning) streamDiagnostic.cancel()
                        else runStreamDiagnostics(StreamDiagnosticMode.ADVANCED)
                    }
                )
            }
        }

        if (generalDiagnostic.status != NetworkTestState.Idle) {
            item(key = "speed_results") {
                SettingsGroupCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(NuvioTheme.spacing.xs),
                        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
                    ) {
                        Text(
                            text = stringResource(R.string.network_results_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = NuvioTheme.colors.TextSecondary
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xl)
                        ) {
                            NetworkMetricCard(
                                modifier = Modifier.weight(1f),
                                icon = Icons.Default.Timer,
                                label = stringResource(R.string.network_http_response_label),
                                value = generalDiagnostic.latencyMs?.let { "$it ms" },
                                loading = generalDiagnostic.status == NetworkTestState.TestingLatency
                            )
                            NetworkMetricCard(
                                modifier = Modifier.weight(1f),
                                icon = Icons.Default.Speed,
                                label = stringResource(R.string.network_download_label),
                                value = generalDiagnostic.downloadMbps?.let { "%.1f Mbps".format(it) },
                                loading = generalDiagnostic.status == NetworkTestState.TestingDownload
                            )
                        }

                        if (generalDiagnostic.status == NetworkTestState.Error && generalDiagnostic.errorMessage != null) {
                            Text(
                                text = stringResource(R.string.network_error_prefix, generalDiagnostic.errorMessage!!),
                                style = MaterialTheme.typography.bodySmall,
                                color = NuvioTheme.colors.Error
                            )
                        }

                        Text(
                            text = generalDiagnostic.resultScope ?: stringResource(R.string.network_test_provider_scope),
                            style = MaterialTheme.typography.labelSmall,
                            color = NuvioTheme.colors.TextSecondary.copy(alpha = 0.45f)
                        )
                    }
                }
            }
        }

        if (streamDiagnostic.status != "Idle") {
            item(key = "stream_speed_results") {
                SettingsGroupCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(NuvioTheme.spacing.xs),
                        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.stream_test_section_header),
                                style = MaterialTheme.typography.titleSmall,
                                color = NuvioTheme.colors.TextSecondary
                            )

                            val bitrateMbps = streamDiagnostic.bitrate?.takeIf { it > 0 }?.let { it.toDouble() / 1_000_000.0 }
                            if (bitrateMbps != null) {
                                Text(
                                    text = stringResource(if (streamDiagnostic.bitrateIsMux) R.string.stream_diagnostic_mux_bitrate else R.string.stream_test_video_bitrate, "%.1f Mbps".format(bitrateMbps)),
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                    color = NuvioTheme.colors.TextPrimary
                                )
                            }
                        }

                        Column(
                            verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xs)
                        ) {
                            streamDiagnostic.rows.forEach { (label, speed) ->
                                StreamTestResultRow(
                                    label = label,
                                    speed = speed,
                                    note = streamDiagnostic.notes[label],
                                    isRunning = streamDiagnostic.status == label && speed == null &&
                                        streamDiagnostic.notes[label] == null
                                )
                            }

                            if (streamDiagnostic.status == "Error" && streamDiagnostic.error != null) {
                                Text(
                                    text = stringResource(R.string.stream_test_error_prefix, streamDiagnostic.error!!),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = NuvioTheme.colors.Error
                                )
                            }

                            streamDiagnostic.verdict?.let { verdict ->
                                Text(
                                    text = verdict,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = NuvioTheme.colors.TextPrimary
                                )
                            }

                            streamDiagnostic.resultScope?.let { observation ->
                                Text(text = observation, style = MaterialTheme.typography.bodySmall,
                                    color = NuvioTheme.colors.TextSecondary)
                            }

                            if (streamDiagnostic.status == "Done") {
                                Text(
                                    text = stringResource(R.string.stream_test_caveat),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NuvioTheme.colors.TextSecondary.copy(alpha = 0.6f)
                                )
                            }
                        }
                    }
                }
            }
        }

        item(key = "assessment_header") {
            Text(
                text = stringResource(R.string.assessment_section_header),
                style = MaterialTheme.typography.titleSmall,
                color = NuvioTheme.colors.TextTertiary,
                modifier = Modifier.padding(top = NuvioTheme.spacing.xs)
            )
        }

        deviceAssessmentItems(
            state = assessmentState,
            diagnostics = dvDiagnostics,
            onRun = {
                runDeviceAssessment(
                    scope = scope,
                    context = context,
                    state = assessmentState,
                    settings = dvPlayerSettings,
                    diagnostics = dvDiagnostics,
                    extraHeaders = playbackVm.serverAuthHeaders(dvDiagnostics.streamUrl),
                    profileId = activeProfileId,
                    networkIdentity = { networkMonitor.token() },
                    inputIdentity = { latestAssessmentInputs },
                    deviceFactsCurrent = { assessed -> assessmentFactsCurrent(context, dvPlayerSettings, assessed) },
                    networkLabel = routeLabel(context.getString(R.string.assessment_default_network))
                )
            },
            onCancel = { assessmentState.cancel() },
            onApply = {
                runApplyAssessment(scope = scope, context = context, state = assessmentState)
            },
            onRevert = {
                runRevertAssessment(scope = scope, context = context, state = assessmentState)
            }
        )

        item(key = "clear_cw_cache") {
            SettingsGroupCard(
                modifier = Modifier.fillMaxWidth(),
                title = stringResource(R.string.advanced_section_cache)
            ) {
                var cleared by remember { mutableStateOf(false) }
                SettingsActionRow(
                    title = stringResource(R.string.advanced_clear_cw_cache),
                    subtitle = if (cleared) {
                        stringResource(R.string.advanced_clear_cw_cache_done)
                    } else {
                        stringResource(R.string.advanced_clear_cw_cache_subtitle)
                    },
                    onClick = {
                        if (!cleared) {
                            val entryPoint = dagger.hilt.android.EntryPointAccessors
                                .fromApplication(
                                    context.applicationContext,
                                    ClearCwCacheEntryPoint::class.java
                                )
                            // The profile the user cleared from, before any switch can land.
                            val profileId = entryPoint.profileManager().activeProfileId.value
                            scope.launch {
                                entryPoint.cwEnrichmentCache().clearAll(profileId)
                                cleared = true
                            }
                        }
                    }
                )
            }
        }

        item(key = "clear_image_cache") {
            SettingsGroupCard(modifier = Modifier.fillMaxWidth()) {
                PosterUpdatesRow(
                    selected = uiState.posterUpdateInterval,
                    onSelected = { viewModel.onEvent(AdvancedSettingsEvent.SetPosterUpdateInterval(it)) }
                )
                // 0 = idle, 1 = clearing, 2 = done
                var clearState by remember { mutableStateOf(0) }
                SettingsActionRow(
                    title = stringResource(R.string.advanced_clear_image_cache),
                    subtitle = when (clearState) {
                        1 -> stringResource(R.string.advanced_clear_image_cache_working)
                        2 -> stringResource(R.string.advanced_clear_image_cache_done)
                        else -> stringResource(R.string.advanced_clear_image_cache_subtitle)
                    },
                    onClick = {
                        if (clearState == 0) {
                            clearState = 1
                            scope.launch {
                                val entryPoint = dagger.hilt.android.EntryPointAccessors
                                    .fromApplication(
                                        context.applicationContext,
                                        ClearImageCacheEntryPoint::class.java
                                    )
                                withContext(Dispatchers.IO) {
                                    // Coil 3.3.0: DiskCache.clear() and
                                    // MemoryCache.clear() both exist; the
                                    // memory cache is lock-guarded so an IO
                                    // thread call is safe.
                                    val loader = coil3.SingletonImageLoader
                                        .get(context.applicationContext)
                                    runCatching { loader.memoryCache?.clear() }
                                    runCatching { loader.diskCache?.clear() }
                                    com.nuvio.tv.core.image.HomePostersOnDisk.clear()
                                    runCatching { entryPoint.okHttpClient().cache?.evictAll() }
                                    runCatching { entryPoint.validatedOkHttpClient().cache?.evictAll() }
                                    runCatching { entryPoint.catalogRepository().clearCaches() }
                                }
                                entryPoint.homeRefreshSignal().requestRefresh()
                                clearState = 2
                            }
                        }
                    }
                )
            }
        }

        if (dvPlayerSettings.internalPlayerEngine == InternalPlayerEngine.EXOPLAYER ||
            dvPlayerSettings.internalPlayerEngine == InternalPlayerEngine.AUTO) {
            item(key = "dv_conversion_mode") {
                val overrideEnabled = dvPlayerSettings.dv7HandlingMode == Dv7HandlingMode.DV81_LIBDOVI
                var showModeDialog by remember { mutableStateOf(false) }
                val modeOptions = listOf(
                    SettingsPickerOption(
                        -1,
                        stringResource(R.string.dv7_libdovi_mode_none_title),
                        stringResource(R.string.dv7_libdovi_mode_none_sub)
                    ),
                    SettingsPickerOption(0, stringResource(R.string.dv7_libdovi_mode_0_title), stringResource(R.string.dv7_libdovi_mode_0_sub)),
                    SettingsPickerOption(1, stringResource(R.string.dv7_libdovi_mode_1_title), stringResource(R.string.dv7_libdovi_mode_1_sub)),
                    SettingsPickerOption(2, stringResource(R.string.dv7_libdovi_mode_2_title), stringResource(R.string.dv7_libdovi_mode_2_sub)),
                    SettingsPickerOption(3, stringResource(R.string.dv7_libdovi_mode_3_title), stringResource(R.string.dv7_libdovi_mode_3_sub)),
                    SettingsPickerOption(4, stringResource(R.string.dv7_libdovi_mode_4_title), stringResource(R.string.dv7_libdovi_mode_4_sub))
                )
                val effectiveOverride = if (overrideEnabled) dvPlayerSettings.dv7LibdoviModeOverride else -1
                val currentLabel = modeOptions.firstOrNull { it.value == effectiveOverride }?.title
                    ?: modeOptions.first().title
                SettingsGroupCard(
                    modifier = Modifier.fillMaxWidth(),
                    title = stringResource(R.string.advanced_section_dv_diagnostics)
                ) {
                    SettingsActionRow(
                        title = stringResource(R.string.dv7_libdovi_mode_row_title),
                        subtitle = stringResource(R.string.dv7_libdovi_mode_caption),
                        value = currentLabel,
                        onClick = { showModeDialog = true },
                        enabled = overrideEnabled
                    )
                }
                if (showModeDialog) {
                    SettingsSingleChoiceDialog(
                        title = stringResource(R.string.dv7_libdovi_mode_row_title),
                        subtitle = stringResource(R.string.dv7_libdovi_mode_caption),
                        options = modeOptions,
                        selectedValue = effectiveOverride,
                        onOptionSelected = { value ->
                            scope.launch { playbackVm.setDv7LibdoviModeOverride(value) }
                            showModeDialog = false
                        },
                        onDismiss = { showModeDialog = false },
                        width = 460.dp,
                        maxHeight = 360.dp
                    )
                }
            }

            diagnosticsCardItems(
                diagnostics = dvDiagnostics,
                dvCurrentlyEnabled = dvPlayerSettings.dv7HandlingMode != Dv7HandlingMode.OFF,
                tunnelStallClasses = rememberedTunnelStallClasses(dvPlayerSettings)
            )
        }

        item(key = "playback_fixes") {
            SettingsGroupCard(modifier = Modifier.fillMaxWidth(), title = stringResource(R.string.settings_playback)) {
                PlaybackFixesFold(
                    settings = dvPlayerSettings,
                    releaseDecoderOnBackground = releaseDecoderOnBackground,
                    zeroDoviLevel5 = zeroDoviLevel5,
                    onUpdate = onPlaybackUpdate,
                    onOpenDialog = { playbackDialog = it }
                )
            }
        }

        item(key = "experience_mode_settings") {
            SettingsGroupCard(
                modifier = Modifier.fillMaxWidth(),
                title = stringResource(R.string.experience_mode_group_title)
            ) {
                SettingsActionRow(
                    title = stringResource(R.string.experience_mode_switch_to_essential),
                    subtitle = stringResource(R.string.experience_mode_switch_to_essential_subtitle),
                    value = stringResource(R.string.experience_mode_advanced),
                    onClick = { showExperienceModeConfirmation = true }
                )
            }
        }
    }
        SettingsVerticalScrollIndicators(state = networkListState)
    }

    if (showExperienceModeConfirmation) {
        ExperienceModeConfirmationDialog(
            targetMode = ExperienceMode.ESSENTIAL,
            onConfirm = { experienceModeViewModel.setMode(ExperienceMode.ESSENTIAL) },
            onDismiss = { showExperienceModeConfirmation = false }
        )
    }
}

@Composable
private fun PosterUpdatesRow(
    selected: com.nuvio.tv.core.image.PosterUpdateInterval,
    onSelected: (com.nuvio.tv.core.image.PosterUpdateInterval) -> Unit
) {
    var showDialog by remember { mutableStateOf(false) }
    val options = listOf(
        SettingsPickerOption(
            com.nuvio.tv.core.image.PosterUpdateInterval.EVERY_START,
            stringResource(R.string.advanced_poster_updates_every_start),
            stringResource(R.string.advanced_poster_updates_every_start_desc)
        ),
        SettingsPickerOption(
            com.nuvio.tv.core.image.PosterUpdateInterval.DAILY,
            stringResource(R.string.advanced_poster_updates_daily),
            stringResource(R.string.advanced_poster_updates_daily_desc)
        ),
        SettingsPickerOption(
            com.nuvio.tv.core.image.PosterUpdateInterval.WEEKLY,
            stringResource(R.string.advanced_poster_updates_weekly),
            stringResource(R.string.advanced_poster_updates_weekly_desc)
        ),
        SettingsPickerOption(
            com.nuvio.tv.core.image.PosterUpdateInterval.MONTHLY,
            stringResource(R.string.advanced_poster_updates_monthly),
            stringResource(R.string.advanced_poster_updates_monthly_desc)
        )
    )
    SettingsActionRow(
        title = stringResource(R.string.advanced_poster_updates),
        subtitle = stringResource(R.string.advanced_poster_updates_subtitle),
        value = options.firstOrNull { it.value == selected }?.title,
        onClick = { showDialog = true }
    )
    if (showDialog) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.advanced_poster_updates),
            subtitle = stringResource(R.string.advanced_poster_updates_dialog_subtitle),
            options = options,
            selectedValue = selected,
            onOptionSelected = {
                onSelected(it)
                showDialog = false
            },
            onDismiss = { showDialog = false },
            width = 460.dp,
            maxHeight = 420.dp
        )
    }
}

// Only a running test spins, and the angle is read while drawing, so the cards are not rebuilt each frame.
@Composable
private fun Modifier.networkMetricSpin(): Modifier {
    val rotation = rememberInfiniteTransition(label = "spin").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(1000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "rotation"
    )
    return graphicsLayer { rotationZ = rotation.value }
}

@Composable
private fun NetworkMetricCard(
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String?,
    loading: Boolean
) {
    Column(
        modifier = modifier.padding(NuvioTheme.spacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.sm)
    ) {
        Icon(
            imageVector = if (loading) Icons.Default.Refresh else icon,
            contentDescription = null,
            modifier = Modifier
                .size(28.dp)
                .then(if (loading) Modifier.networkMetricSpin() else Modifier),
            tint = if (loading) Color.White else Color.White
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = NuvioTheme.colors.TextSecondary
        )
        Text(
            text = when {
                loading -> "..."
                value != null -> value.keepLtr()
                else -> "–"
            },
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
            color = if (value != null && !loading) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextTertiary
        )
    }
}

@Composable
private fun StreamTestResultRow(
    label: String,
    speed: Double?,
    note: StreamSweepEngine.PassNote? = null,
    isRunning: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f, fill = false)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = NuvioTheme.colors.TextSecondary
            )
            note?.detail?.let { detail ->
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = NuvioTheme.colors.TextTertiary
                )
            }
        }
        Text(
            text = when {
                isRunning -> stringResource(R.string.stream_test_btn_running)
                speed != null -> "%.1f Mbps".format(speed).keepLtr()
                note != null -> note.state
                else -> "---"
            },
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
            color = if (speed != null && !isRunning) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextTertiary
        )
    }
}
