package com.nuvio.tv.ui.screens.settings

import com.nuvio.tv.ui.v2.components.arcSurfaceColor
import com.nuvio.tv.ui.theme.NuvioTheme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.core.player.BufferAhead
import com.nuvio.tv.core.player.thumbnail.SeekThumbMode
import com.nuvio.tv.core.player.thumbnail.SeekThumbnailPreferences
import com.nuvio.tv.core.player.thumbnail.SeekThumbnails
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.data.local.VodCacheSizeMode
import com.nuvio.tv.ui.screens.player.NuvioExoPlayerPerformanceHelper

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun PlaybackBufferNetworkSection(
    settings: PlayerSettings,
    onUpdate: PlaybackSettingsUpdate,
    onMemorySettingChanged: () -> Unit
) {
    val updateMemory: PlaybackSettingsUpdate = { block ->
        onUpdate(block)
        onMemorySettingChanged()
    }
    val context = LocalContext.current
    val isSupported = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O
    var showPerformanceModeWarning by remember { mutableStateOf(false) }
    var showChoice by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf(false) }
    var byHand by rememberSaveable { mutableStateOf(bufferingByHand(settings)) }
    SettingsActionRow(
        title = stringResource(R.string.settings_buffering),
        subtitle = stringResource(R.string.settings_buffering_sub),
        value = stringResource(if (byHand || bufferingByHand(settings)) R.string.settings_by_hand else R.string.playback_net_connections_auto),
        onClick = { showChoice = true }
    )
    if (showChoice) {
        BufferingDialog(
            byHand = byHand || bufferingByHand(settings),
            onChosen = { hand ->
                byHand = hand
                found = false
                if (!hand) updateMemory { setBufferingAutomatic() }
                showChoice = false
            },
            onDismiss = { showChoice = false }
        )
    }
    // A search result for one of the rows shows them, without choosing anything.
    val wanted = LocalSettingsJump.current?.target?.entry?.let(::isBufferingRow) == true
    LaunchedEffect(wanted) { if (wanted) found = true }
    if (byHand || found || wanted || bufferingByHand(settings)) {
        SettingsToggleRow(
            title = stringResource(R.string.playback_net_nuvio_performance_mode),
            subtitle = stringResource(R.string.playback_net_native_memory_sub),
            checked = isSupported && settings.nuvioPerformanceModeEnabled,
            onToggle = {
                if (isSupported) {
                    updateMemory { setNuvioPerformanceModeEnabled(!settings.nuvioPerformanceModeEnabled) }
                } else {
                    showPerformanceModeWarning = true
                }
            }
        )
        if (!isSupported && showPerformanceModeWarning) {
            SettingsNote(
                text = stringResource(R.string.playback_net_nuvio_performance_mode_not_supported),
                tone = SettingsNoteTone.Danger
            )
        } else if (isSupported && settings.nuvioPerformanceModeEnabled) {
            SettingsNote(
                text = stringResource(
                    R.string.playback_net_device_memory_auto,
                    NuvioExoPlayerPerformanceHelper.getFriendlyRamLabel(context),
                    NuvioExoPlayerPerformanceHelper.getAutoBufferMb(context)
                )
            )
        }
        SettingsToggleRow(
            title = stringResource(R.string.playback_buffer_custom),
            subtitle = stringResource(R.string.playback_buffer_custom_desc),
            checked = settings.bufferEngineEnabled,
            onToggle = {
                val enable = !settings.bufferEngineEnabled
                if (enable) {
                    updateMemory { setBufferEngineEnabled(true) }
                } else {
                    onUpdate { setBufferEngineEnabled(false) }
                }
            }
        )
        if (settings.bufferEngineEnabled) {
            CustomBufferControls(settings = settings, onUpdate = onUpdate, updateMemory = updateMemory)
        }
        SettingsSectionLabel(text = stringResource(R.string.playback_cache_header))
        DiskCacheControls(settings = settings, onUpdate = onUpdate)
        SettingsSectionLabel(text = stringResource(R.string.playback_network_label))
        SettingsToggleRow(
            title = stringResource(R.string.playback_net_auto_speedup),
            subtitle = stringResource(R.string.playback_net_auto_speedup_sub),
            checked = settings.autoSpeedupEnabled,
            onToggle = { onUpdate { setAutoSpeedupEnabled(!settings.autoSpeedupEnabled) } }
        )
        if (settings.autoSpeedupEnabled && settings.parallelNetworkEnabled) {
            SettingsNote(text = stringResource(R.string.playback_net_auto_speedup_custom_note))
        }
        ParallelNetworkControls(settings = settings, updateMemory = updateMemory)
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun CustomBufferControls(
    settings: PlayerSettings,
    onUpdate: PlaybackSettingsUpdate,
    updateMemory: PlaybackSettingsUpdate
) {
    val context = LocalContext.current
    val buffer = settings.bufferSettings
    val isNativeMemory = settings.nuvioPerformanceModeEnabled
    val durationStep = if (isNativeMemory) 10 else 5

    val budgetManaged = settings.bufferBudgetManaged
    val parallelOverheadMb = if (settings.parallelNetworkEnabled && settings.useParallelConnections) {
        MemoryBudget.parallelOverheadMb(
            settings.parallelConnectionCount,
            Math.ceil(settings.parallelChunkSizeKb / 1024.0).toInt()
        )
    } else {
        0
    }
    val safeMaxMb = if (isNativeMemory) {
        NuvioExoPlayerPerformanceHelper.getSafeNativeMemoryLimitMb(context)
    } else {
        MemoryBudget.maxBufferMb(parallelOverheadMb)
    }
    val warningMaxMb = if (isNativeMemory) {
        NuvioExoPlayerPerformanceHelper.getWarningNativeMemoryLimitMb(context)
    } else {
        (((MemoryBudget.budgetMb * 1.25f).toInt() - parallelOverheadMb) / MemoryBudget.BUFFER_STEP_MB * MemoryBudget.BUFFER_STEP_MB)
            .coerceIn(MemoryBudget.MIN_BUFFER_MB, MemoryBudget.MAX_BUFFER_MB)
            .coerceAtMost(BufferSettingsNumbers.CUSTOM_ENGINE_MAX_MB)
    }
    val maxBufferSizeMb = when {
        !settings.allowLargeTargetBuffer -> warningMaxMb
        isNativeMemory -> PlayerSettings.LARGE_TARGET_BUFFER_MAX_MB
        else -> PlayerSettings.LARGE_TARGET_BUFFER_MAX_MB.coerceAtMost(BufferSettingsNumbers.CUSTOM_ENGINE_MAX_MB)
    }
    val minBufferSizeMb = MemoryBudget.MIN_TARGET_BUFFER_MB.coerceAtMost(maxBufferSizeMb)
    // The automatic size for this box, before playback lowers it to what is free.
    val autoSizeMb = if (isNativeMemory) {
        NuvioExoPlayerPerformanceHelper.getAutoBufferMb(context)
    } else {
        (MemoryBudget.autoBudgetMb - parallelOverheadMb)
            .coerceAtLeast(MemoryBudget.MIN_BUFFER_MB)
            .coerceAtMost(BufferSettingsNumbers.CUSTOM_ENGINE_MAX_MB)
    }
    val bufferSizeMb = if (budgetManaged) {
        autoSizeMb.coerceIn(minBufferSizeMb, maxBufferSizeMb)
    } else {
        MemoryBudget
            .effectiveBufferMb(buffer.targetBufferSizeMb)
            .coerceIn(minBufferSizeMb, maxBufferSizeMb)
    }

    SettingsSectionLabel(text = stringResource(R.string.playback_buffer_header))
    SettingsNote(text = stringResource(R.string.playback_buffer_warning), tone = SettingsNoteTone.Warning)

    val playbackMb = BufferSettingsNumbers.playbackBufferMb(
        bufferSizeMb, budgetManaged, isNativeMemory, com.nuvio.tv.core.player.BufferSizing.lastPlaybackBudget
    )
    val reach = BufferSettingsNumbers.reach(playbackMb)
    val aheadSeconds = buffer.bufferAheadMs / 1000
    SliderSettingsItem(
        title = stringResource(R.string.playback_buffer_ahead),
        subtitle = stringResource(R.string.playback_buffer_ahead_sub),
        value = aheadSeconds,
        valueText = "${aheadSeconds}s",
        minValue = BufferAhead.MIN_MS / 1000,
        maxValue = BufferAhead.limitMs(isNativeMemory) / 1000,
        step = durationStep,
        onValueChange = { seconds -> onUpdate { setBufferAheadMs(seconds * 1000) } }
    )
    SettingsNote(
        text = stringResource(R.string.playback_buffer_ahead_reach, reach.mb, reach.remuxSeconds, reach.webFileSeconds)
    )
    if (BufferSettingsNumbers.remuxCannotFill(aheadSeconds, reach)) {
        SettingsNote(
            text = stringResource(R.string.playback_buffer_ahead_over_remux, reach.remuxSeconds),
            tone = SettingsNoteTone.Warning
        )
    }

    val initialSeconds = buffer.bufferForPlaybackMs / 1000
    SliderSettingsItem(
        title = stringResource(R.string.playback_buffer_initial),
        subtitle = stringResource(R.string.playback_buffer_initial_sub),
        value = initialSeconds,
        valueText = "${initialSeconds}s",
        minValue = 1,
        maxValue = 60,
        step = 1,
        onValueChange = { seconds -> onUpdate { setBufferForPlaybackMs(seconds * 1000) } }
    )
    if (BufferSettingsNumbers.remuxCannotFill(initialSeconds, reach)) {
        SettingsNote(
            text = stringResource(R.string.playback_buffer_remux_cannot_fill, reach.remuxSeconds),
            tone = SettingsNoteTone.Warning
        )
    }

    val afterRebufferSeconds = buffer.bufferForPlaybackAfterRebufferMs / 1000
    SliderSettingsItem(
        title = stringResource(R.string.playback_buffer_after_rebuffer),
        subtitle = stringResource(R.string.playback_buffer_after_rebuffer_sub),
        value = afterRebufferSeconds,
        valueText = "${afterRebufferSeconds}s",
        minValue = 1,
        maxValue = 120,
        step = 1,
        onValueChange = { seconds -> onUpdate { setBufferForPlaybackAfterRebufferMs(seconds * 1000) } }
    )
    if (BufferSettingsNumbers.remuxCannotFill(afterRebufferSeconds, reach)) {
        SettingsNote(
            text = stringResource(R.string.playback_buffer_remux_cannot_fill, reach.remuxSeconds),
            tone = SettingsNoteTone.Warning
        )
    }

    SliderSettingsItem(
        title = stringResource(R.string.playback_buffer_back),
        subtitle = stringResource(R.string.playback_buffer_back_sub),
        value = buffer.backBufferDurationMs / 1000,
        valueText = "${buffer.backBufferDurationMs / 1000}s",
        minValue = 0,
        maxValue = 120,
        step = 5,
        onValueChange = { seconds -> onUpdate { setBufferBackBufferDurationMs(seconds * 1000) } }
    )
    if (buffer.backBufferDurationMs > 0) {
        val kept = BufferSettingsNumbers.backBufferKept(
            buffer.backBufferDurationMs, playbackMb, isNativeMemory, buffer.bufferAheadMs
        )
        SettingsNote(
            text = if (kept != null) {
                stringResource(R.string.playback_buffer_back_fitted, playbackMb, kept.seconds, kept.mb)
            } else {
                stringResource(R.string.playback_buffer_back_fitted_none, playbackMb)
            }
        )
    }

    SettingsToggleRow(
        title = stringResource(R.string.playback_buffer_managed),
        subtitle = stringResource(R.string.playback_buffer_managed_desc),
        checked = settings.bufferBudgetManaged,
        onToggle = { updateMemory { setBufferBudgetManaged(!settings.bufferBudgetManaged) } }
    )

    SliderSettingsItem(
        title = stringResource(R.string.playback_buffer_target),
        subtitle = stringResource(R.string.playback_buffer_target_size_sub),
        value = bufferSizeMb,
        valueText = "$bufferSizeMb MB",
        minValue = minBufferSizeMb,
        maxValue = maxBufferSizeMb,
        step = MemoryBudget.BUFFER_STEP_MB,
        onValueChange = { mb -> updateMemory { setBufferTargetSizeMb(mb) } },
        enabled = !budgetManaged
    )
    if (budgetManaged) {
        SettingsNote(
            text = stringResource(R.string.playback_buffer_target_managed_hint)
        )
    }
    // Above the automatic size playback may stutter; the line uses the box's total memory, not what is free now.
    val ramKnown = NuvioExoPlayerPerformanceHelper.getDevicePhysicalRamBytes(context) > 0L
    val stutterLimitMb = BufferSettingsNumbers.stutterLimitMb(isNativeMemory, ramKnown, autoSizeMb, safeMaxMb)
    if (!budgetManaged && bufferSizeMb > stutterLimitMb) {
        val isDanger = bufferSizeMb > warningMaxMb
        SettingsNote(
            text = when {
                isDanger -> stringResource(R.string.playback_buffer_target_danger_warning, warningMaxMb)
                ramKnown -> stringResource(
                    R.string.playback_buffer_target_stutter_warning,
                    NuvioExoPlayerPerformanceHelper.getFriendlyRamLabel(context),
                    stutterLimitMb
                )
                else -> stringResource(R.string.playback_buffer_target_warning, safeMaxMb)
            },
            tone = if (isDanger) SettingsNoteTone.Danger else SettingsNoteTone.Warning
        )
    }

    SettingsToggleRow(
        title = stringResource(R.string.playback_buffer_allow_large),
        subtitle = stringResource(R.string.playback_buffer_allow_large_desc),
        checked = settings.allowLargeTargetBuffer,
        onToggle = { updateMemory { setAllowLargeTargetBuffer(!settings.allowLargeTargetBuffer) } },
        enabled = !settings.bufferBudgetManaged
    )

    SettingsResetButton(
        text = stringResource(R.string.playback_reset_to_default),
        onClick = { updateMemory { resetBufferSettingsToDefaults() } }
    )
}

@Composable
private fun DiskCacheControls(
    settings: PlayerSettings,
    onUpdate: PlaybackSettingsUpdate
) {
    val context = LocalContext.current

    SettingsToggleRow(
        title = stringResource(R.string.playback_cache_vod),
        subtitle = stringResource(R.string.playback_cache_vod_sub),
        checked = settings.vodCacheEnabled,
        onToggle = { onUpdate { setVodCacheEnabled(!settings.vodCacheEnabled) } },
        expandSubtitleOnFocus = true
    )

    if (!settings.vodCacheEnabled) return

    val autoMode = settings.vodCacheSizeMode == VodCacheSizeMode.AUTO
    SettingsToggleRow(
        title = stringResource(R.string.playback_cache_auto_size),
        subtitle = stringResource(R.string.playback_cache_auto_size_sub),
        checked = autoMode,
        onToggle = {
            onUpdate { setVodCacheSizeMode(if (autoMode) VodCacheSizeMode.MANUAL else VodCacheSizeMode.AUTO) }
        },
        modifier = Modifier.padding(start = NuvioTheme.spacing.xxl)
    )

    val freeDiskBytes = context.cacheDir.usableSpace.coerceAtLeast(0L)
    val maxManualCacheMb = resolveManualVodCacheMaxMb(freeDiskBytes)
    if (!autoMode) {
        val manualCacheMb = settings.vodCacheSizeMb.coerceIn(PlayerSettings.MIN_VOD_CACHE_SIZE_MB, maxManualCacheMb)
        SliderSettingsItem(
            title = stringResource(R.string.playback_cache_vod_size),
            subtitle = stringResource(R.string.playback_cache_vod_size_sub),
            value = manualCacheMb,
            valueText = "$manualCacheMb MB",
            minValue = PlayerSettings.MIN_VOD_CACHE_SIZE_MB,
            maxValue = maxManualCacheMb,
            step = 50,
            onValueChange = { mb -> onUpdate { setVodCacheSizeMb(mb) } }
        )
    }

    val rangeInfo = stringResource(R.string.playback_cache_info_range, PlayerSettings.MIN_VOD_CACHE_SIZE_MB, maxManualCacheMb)
    val autoInfo = stringResource(R.string.playback_cache_info_auto)
    val headroomInfo = stringResource(R.string.playback_cache_info_manual_headroom, VOD_CACHE_FREE_SPACE_RESERVE_MB.toInt())
    val freeDiskInfo = stringResource(R.string.playback_cache_info_free_disk, formatStorageSize(freeDiskBytes))
    val restartInfo = stringResource(R.string.playback_cache_info_restart)
    SettingsNote(
        text = buildString {
            append(rangeInfo)
            append(" ")
            append(autoInfo)
            append(" ")
            append(headroomInfo)
            if (!autoMode) {
                append(" ")
                append(freeDiskInfo)
                append(" ")
                append(restartInfo)
            }
        }
    )
    SettingsNote(text = stringResource(R.string.playback_cache_write_warning), tone = SettingsNoteTone.Warning)
}

@Composable
private fun ParallelNetworkControls(
    settings: PlayerSettings,
    updateMemory: PlaybackSettingsUpdate
) {
    val connections = ConnectionsChoice.from(
        settings.parallelNetworkEnabled,
        settings.useParallelConnections,
        settings.parallelConnectionCount
    )
    SliderSettingsItem(
        title = stringResource(R.string.playback_net_connections),
        subtitle = stringResource(R.string.playback_net_connections_sub),
        values = ConnectionsChoice.values(MemoryBudget.maxConnections(settings.nuvioPerformanceModeEnabled)),
        selected = connections,
        valueText = if (connections == ConnectionsChoice.AUTOMATIC) {
            stringResource(R.string.playback_net_connections_auto)
        } else {
            connections.toString()
        },
        onValueChange = { choice ->
            updateMemory {
                when (choice) {
                    ConnectionsChoice.AUTOMATIC -> setParallelNetworkEnabled(false)
                    1 -> {
                        setUseParallelConnections(false)
                        setParallelNetworkEnabled(true)
                    }
                    else -> {
                        setParallelConnectionCount(choice)
                        setUseParallelConnections(true)
                        setParallelNetworkEnabled(true)
                    }
                }
            }
        }
    )

    if (connections >= 2) {
        val totalRamBytes = NuvioExoPlayerPerformanceHelper.getDevicePhysicalRamBytes(LocalContext.current)
        if (BufferSettingsNumbers.connectionCountTooHigh(totalRamBytes, settings.parallelConnectionCount)) {
            SettingsNote(
                text = stringResource(
                    R.string.playback_net_connection_count_small_box,
                    NuvioExoPlayerPerformanceHelper.getFriendlyRamLabel(LocalContext.current)
                ),
                tone = SettingsNoteTone.Warning
            )
        }

        val maxChunkSizeMb = if (settings.nuvioPerformanceModeEnabled) {
            MemoryBudget.customMaxChunkMb(LocalContext.current, settings)
        } else {
            MemoryBudget.maxChunkMb(
                MemoryBudget.effectiveBufferMb(settings.bufferSettings.targetBufferSizeMb),
                settings.parallelConnectionCount
            )
        }
        val chunkSizes = PARALLEL_CHUNK_SIZES.filter { it.first <= maxChunkSizeMb * 1024 }
        val currentKb = settings.parallelChunkSizeKb
        val currentIndex = chunkSizes.indexOfLast { it.first <= currentKb }.coerceAtLeast(0)
        SliderSettingsItem(
            title = stringResource(R.string.playback_net_chunk_size),
            subtitle = stringResource(R.string.playback_net_chunk_size_sub),
            value = currentIndex,
            valueText = chunkSizes.getOrNull(currentIndex)?.second ?: "${currentKb / 1024} MB",
            minValue = 0,
            maxValue = (chunkSizes.size - 1).coerceAtLeast(0),
            step = 1,
            onValueChange = { index ->
                chunkSizes.getOrNull(index)?.let { (kb, _) -> updateMemory { setParallelChunkSizeKb(kb) } }
            }
        )
        SettingsNote(text = stringResource(R.string.playback_net_chunk_size_small_note))
    }

    if (connections != ConnectionsChoice.AUTOMATIC) {
        SettingsResetButton(
            text = stringResource(R.string.playback_reset_to_default),
            onClick = { updateMemory { resetNetworkSettingsToDefaults() } }
        )
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun PlaybackMemoryUsageCard(settings: PlayerSettings) {
    val context = LocalContext.current
    val parallelEnabled = settings.useParallelConnections && settings.parallelNetworkEnabled
    val chunkSizeMb = Math.ceil(MemoryBudget.customChunkKb(context, settings) / 1024.0).toInt()
    val automaticTarget = !(settings.bufferEngineEnabled && !settings.bufferBudgetManaged)
    val parallelOverheadMb = if (parallelEnabled) MemoryBudget.parallelOverheadMb(settings.parallelConnectionCount, chunkSizeMb) else 0
    val effectiveBufferMb = when {
        settings.nuvioPerformanceModeEnabled -> {
            if (settings.bufferEngineEnabled && !settings.bufferBudgetManaged) {
                MemoryBudget.effectiveBufferMb(settings.bufferSettings.targetBufferSizeMb)
            } else {
                NuvioExoPlayerPerformanceHelper.getAutoBufferMb(context)
            }
        }
        settings.bufferEngineEnabled -> {
            if (settings.bufferBudgetManaged) {
                (MemoryBudget.autoBudgetMb - parallelOverheadMb).coerceAtLeast(MemoryBudget.MIN_BUFFER_MB)
            } else {
                MemoryBudget.effectiveBufferMb(settings.bufferSettings.targetBufferSizeMb)
            }.coerceAtMost(BufferSettingsNumbers.CUSTOM_ENGINE_MAX_MB)
        }
        else -> MemoryBudget.defaultBufferSizeMb
    }
    val downloadsMb = when {
        !parallelEnabled -> 0
        // The managed budget already takes the chunks off the buffer, so buffer and downloads share it.
        !settings.nuvioPerformanceModeEnabled && settings.bufferEngineEnabled && settings.bufferBudgetManaged ->
            parallelOverheadMb
        else -> MemoryBudget.displayParallelOverheadMb(
            settings.parallelConnectionCount,
            chunkSizeMb,
            safeNativeLimitMb = if (settings.nuvioPerformanceModeEnabled && automaticTarget) {
                effectiveBufferMb
            } else {
                NuvioExoPlayerPerformanceHelper.getSafeNativeMemoryLimitMb(context)
            },
            reserveBufferMb = effectiveBufferMb,
            deepPathActive = settings.nuvioPerformanceModeEnabled
        )
    }
    val seekThumbsMode by SeekThumbnailPreferences.modeFlow(context)
        .collectAsStateWithLifecycle(initialValue = SeekThumbMode.OFF)
    val seekThumbsMb = if (seekThumbsMode != SeekThumbMode.OFF) {
        remember(seekThumbsMode) { SeekThumbnails.displayMemoryChargeMb(context, seekThumbsMode) }
    } else {
        0
    }
    val totalUsageMb = effectiveBufferMb + downloadsMb + seekThumbsMb
    val totalRamBytes = NuvioExoPlayerPerformanceHelper.getDevicePhysicalRamBytes(context)
    val ramKnown = totalRamBytes > 0L
    val stutterLimitMb = if (settings.nuvioPerformanceModeEnabled) {
        BufferSettingsNumbers.stutterLimitMb(
            true, ramKnown, NuvioExoPlayerPerformanceHelper.getAutoBufferMb(context),
            NuvioExoPlayerPerformanceHelper.getSafeNativeMemoryLimitMb(context)
        )
    } else {
        BufferSettingsNumbers.stutterLimitMb(
            false, ramKnown,
            (MemoryBudget.autoBudgetMb - parallelOverheadMb).coerceAtLeast(MemoryBudget.MIN_BUFFER_MB),
            MemoryBudget.maxBufferMb(parallelOverheadMb)
        )
    }
    val dangerMb = if (settings.nuvioPerformanceModeEnabled) {
        NuvioExoPlayerPerformanceHelper.getWarningNativeMemoryLimitMb(context)
    } else {
        (((MemoryBudget.budgetMb * 1.25f).toInt() - parallelOverheadMb) / MemoryBudget.BUFFER_STEP_MB * MemoryBudget.BUFFER_STEP_MB)
            .coerceAtLeast(MemoryBudget.MIN_BUFFER_MB)
    }
    val usageStatus = BufferSettingsNumbers.cardStatus(
        BufferSettingsNumbers.bufferStatus(effectiveBufferMb, automaticTarget, stutterLimitMb, dangerMb),
        BufferSettingsNumbers.totalStatus(totalUsageMb, totalRamBytes)
    )
    val usageColor = when (usageStatus) {
        MemoryUsageStatus.DANGER -> NuvioTheme.colors.Error
        MemoryUsageStatus.WARNING -> NuvioTheme.colors.Warning
        MemoryUsageStatus.SAFE -> NuvioTheme.colors.Success
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(arcSurfaceColor(NuvioTheme.colors.BackgroundCard), RoundedCornerShape(10.dp))
            .border(NuvioTheme.spacing.hairline, usageColor.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Column {
            Text(
                text = if (downloadsMb > 0) {
                    stringResource(R.string.playback_estimated_memory_parts, totalUsageMb, effectiveBufferMb, downloadsMb)
                } else {
                    stringResource(R.string.playback_estimated_memory_buffer, totalUsageMb, effectiveBufferMb)
                },
                style = MaterialTheme.typography.bodySmall,
                color = usageColor
            )
            if (seekThumbsMb > 0) {
                Text(
                    text = stringResource(R.string.seek_thumbnails_memory_estimate, seekThumbsMb),
                    style = MaterialTheme.typography.bodySmall,
                    color = usageColor.copy(alpha = 0.75f)
                )
            }
        }
    }
}

private val PARALLEL_CHUNK_SIZES = listOf(
    256 to "256 KB",
    512 to "512 KB",
    1024 to "1 MB",
    2048 to "2 MB",
    4096 to "4 MB",
    8192 to "8 MB",
    12288 to "12 MB",
    16384 to "16 MB",
    24576 to "24 MB",
    32768 to "32 MB",
    49152 to "48 MB",
    65536 to "64 MB",
    98304 to "96 MB",
    131072 to "128 MB"
)

@Composable
private fun formatStorageSize(bytes: Long): String {
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    if (gb >= 10.0) return stringResource(R.string.unit_size_gb, String.format("%.0f", gb))
    if (gb >= 1.0) return stringResource(R.string.unit_size_gb, String.format("%.1f", gb))
    val mb = bytes / (1024.0 * 1024.0)
    return stringResource(R.string.unit_size_mb, String.format("%.0f", mb))
}

private fun resolveManualVodCacheMaxMb(freeDiskBytes: Long): Int =
    com.nuvio.tv.core.player.VodCacheSizing.manualMaxMb(freeDiskBytes)

private const val VOD_CACHE_FREE_SPACE_RESERVE_MB = 1024L
