package com.nuvio.tv.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.R
import com.nuvio.tv.ui.screens.player.TvArcAudioOutput
import com.nuvio.tv.core.player.thumbnail.SeekThumbMode
import com.nuvio.tv.core.player.thumbnail.SeekThumbnailPreferences
import com.nuvio.tv.data.local.Dv7HandlingMode
import com.nuvio.tv.data.local.FrameRateMatchingMode
import com.nuvio.tv.data.local.LibassRenderMode
import com.nuvio.tv.data.local.PlayerPreference
import com.nuvio.tv.data.local.PlayerSettings
import kotlinx.coroutines.launch

/** What Arc normally decides by itself, for a file or a box with a problem. */
@Composable
internal fun PlaybackFixesFold(
    settings: PlayerSettings,
    releaseDecoderOnBackground: Boolean,
    zeroDoviLevel5: Boolean,
    onUpdate: PlaybackSettingsUpdate,
    onOpenDialog: (PlaybackDialog) -> Unit
) {
    val enabled = settings.playerPreference != PlayerPreference.EXTERNAL
    val usesExternalPlayer = !enabled
    val isExoEngine = settings.usesExoPlayerEngine
    val changes = playbackFixesChanged(settings, releaseDecoderOnBackground, zeroDoviLevel5)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val seekThumbMode by remember(context) { SeekThumbnailPreferences.modeFlow(context) }.collectAsState(initial = null)
    val seekThumbHardware by remember(context) { SeekThumbnailPreferences.hardwareFlow(context) }.collectAsState(initial = true)
    SettingsFoldRow(
        SettingsFold.FIXES,
        state = if (changes == 0) stringResource(R.string.playback_net_connections_auto) else stringResource(R.string.settings_fold_changed_count, changes)
    ) {
        if (!usesExternalPlayer) {
            SettingsToggleRow(
                title = stringResource(R.string.playback_release_decoder_on_background),
                subtitle = stringResource(R.string.playback_release_decoder_on_background_sub),
                checked = releaseDecoderOnBackground,
                onToggle = { onUpdate { setReleaseDecoderOnBackground(!releaseDecoderOnBackground) } }
            )
        }
        SettingsToggleRow(
            title = stringResource(R.string.autoplay_eager_ready_title),
            subtitle = stringResource(R.string.autoplay_eager_ready_sub),
            checked = settings.streamAutoPlayEagerReadyEnabled,
            onToggle = { onUpdate { setStreamAutoPlayEagerReadyEnabled(!settings.streamAutoPlayEagerReadyEnabled) } }
        )
        SettingsToggleRow(
            title = stringResource(R.string.audio_remember_delay_per_device),
            subtitle = stringResource(R.string.audio_remember_delay_per_device_sub),
            checked = settings.rememberAudioDelayPerDevice,
            onToggle = { onUpdate { setRememberAudioDelayPerDevice(!settings.rememberAudioDelayPerDevice) } },
            enabled = enabled
        )
        if (isExoEngine) {
            SettingsToggleRow(
                title = stringResource(R.string.audio_tunneled),
                subtitle = if (settings.isTunnelingCompatible) {
                    stringResource(R.string.audio_tunneled_sub)
                } else {
                    stringResource(R.string.audio_tunneled_sub_prefer_app)
                },
                checked = settings.effectiveTunnelingEnabled,
                onToggle = { onUpdate { setTunnelingEnabled(!settings.effectiveTunnelingEnabled) } },
                enabled = enabled && settings.isTunnelingCompatible
            )
        }
        if (isExoEngine) {
            val context = LocalContext.current
            val tvArcOutput = remember { TvArcAudioOutput.isActive(context) }
            SettingsToggleRow(
                title = stringResource(R.string.audio_use_system_passthrough),
                subtitle = stringResource(R.string.audio_use_system_passthrough_sub),
                checked = settings.useSystemPassthrough,
                onToggle = { onUpdate { setUseSystemPassthrough(!settings.useSystemPassthrough) } },
                enabled = enabled
            )
            if (tvArcOutput) {
                SettingsActionRow(
                    title = stringResource(R.string.audio_dtshd_tv_passthrough),
                    subtitle = stringResource(R.string.audio_dtshd_tv_passthrough_sub),
                    value = dtsHdTvPassthroughLabel(settings.dtsHdTvPassthrough),
                    enabled = enabled && !settings.useSystemPassthrough,
                    onClick = { onOpenDialog(PlaybackDialog.DTS_HD_TV_PASSTHROUGH) }
                )
            }
        }
        if (settings.useLibass) {
            SettingsActionRow(
                title = stringResource(R.string.sub_libass_render_mode),
                subtitle = if (settings.effectiveTunnelingEnabled)
                    stringResource(R.string.sub_libass_render_mode_tunneled_sub)
                else
                    stringResource(R.string.sub_libass_render_mode_sub),
                value = if (settings.effectiveTunnelingEnabled)
                    libassRenderModeLabel(LibassRenderMode.OVERLAY)
                else
                    libassRenderModeLabel(settings.libassRenderMode),
                onClick = { onOpenDialog(PlaybackDialog.LIBASS_RENDER_MODE) },
                enabled = !settings.effectiveTunnelingEnabled
            )
            SettingsActionRow(
                title = stringResource(R.string.sub_libass_render_scale),
                subtitle = stringResource(R.string.sub_libass_render_scale_sub),
                value = settings.libassRenderScale.label,
                onClick = { onOpenDialog(PlaybackDialog.LIBASS_RENDER_SCALE) },
                enabled = enabled
            )
        }
        if (settings.frameRateMatchingMode != FrameRateMatchingMode.OFF) {
            SettingsActionRow(
                title = stringResource(R.string.playback_afr_settle_delay),
                subtitle = stringResource(R.string.playback_afr_settle_delay_sub),
                value = afrSettleDelayLabel(settings.afrSettleDelaySeconds),
                enabled = enabled,
                onClick = { onOpenDialog(PlaybackDialog.AFR_SETTLE_DELAY) }
            )
        }
        if (settings.usesExoPlayerEngine) {
            val dv81Conversion = settings.dv7HandlingMode == Dv7HandlingMode.DV81_LIBDOVI
            if (dv81Conversion) {
                SettingsToggleRow(
                    title = stringResource(R.string.audio_dv5_to_dv81_title),
                    subtitle = stringResource(R.string.audio_dv5_to_dv81_sub),
                    checked = settings.dv5ToDv81Enabled,
                    onToggle = { onUpdate { setDv5ToDv81Enabled(!settings.dv5ToDv81Enabled) } },
                    enabled = enabled
                )
            }
            SettingsToggleRow(
                title = stringResource(R.string.audio_zero_dovi_l5_title),
                subtitle = stringResource(R.string.audio_zero_dovi_l5_sub),
                checked = zeroDoviLevel5,
                onToggle = { onUpdate { setZeroDoviLevel5(!zeroDoviLevel5) } },
                enabled = enabled
            )
            SettingsToggleRow(
                title = stringResource(R.string.audio_inject_hdr10_sei_title),
                subtitle = stringResource(R.string.audio_inject_hdr10_sei_sub),
                checked = settings.injectHdr10MetadataOnStrip,
                onToggle = { onUpdate { setInjectHdr10MetadataOnStrip(!settings.injectHdr10MetadataOnStrip) } },
                enabled = enabled && (
                    settings.dv7HandlingMode == Dv7HandlingMode.STRIP_DV ||
                        settings.dv7HandlingMode == Dv7HandlingMode.HDR10_BASE_LAYER
                    )
            )
        }
        if (settings.usesMpvEngine) {
            SettingsSectionLabel(text = stringResource(R.string.playback_mpv_decoding_label))
            SettingsActionRow(
                title = stringResource(R.string.audio_mpv_hwdec_title),
                subtitle = null,
                value = mpvHardwareDecodeModeLabel(settings.mpvHardwareDecodeMode),
                enabled = enabled,
                onClick = { onOpenDialog(PlaybackDialog.MPV_HARDWARE_DECODE_MODE) }
            )
            SettingsActionRow(
                title = stringResource(R.string.mpv_direct_decode_title),
                subtitle = stringResource(R.string.mpv_direct_decode_subtitle),
                value = mpvDirectDecodeModeLabel(settings.mpvDirectDecodeMode),
                enabled = enabled,
                onClick = { onOpenDialog(PlaybackDialog.MPV_DIRECT_DECODE_MODE) }
            )
            SettingsToggleRow(
                title = stringResource(R.string.audio_mpv_hi10p_gnext_sw_title),
                subtitle = stringResource(R.string.audio_mpv_hi10p_gnext_sw_subtitle),
                checked = settings.mpvHi10pGnextSoftwareFallbackEnabled,
                onToggle = {
                    onUpdate { setMpvHi10pGnextSoftwareFallbackEnabled(!settings.mpvHi10pGnextSoftwareFallbackEnabled) }
                },
                enabled = enabled
            )
        }
        SettingsToggleRow(
            title = stringResource(R.string.seek_thumbnails_hardware_title),
            subtitle = stringResource(R.string.seek_thumbnails_hardware_subtitle),
            checked = seekThumbHardware,
            onToggle = { scope.launch { SeekThumbnailPreferences.setHardware(context, !seekThumbHardware) } },
            enabled = enabled && seekThumbMode != SeekThumbMode.OFF
        )
    }
}
