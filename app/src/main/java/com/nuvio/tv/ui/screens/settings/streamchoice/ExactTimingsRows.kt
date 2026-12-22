package com.nuvio.tv.ui.screens.settings.streamchoice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.core.build.AppFeaturePolicy
import com.nuvio.tv.data.local.PlayerSettings
import com.nuvio.tv.ui.screens.settings.SettingsSectionLabel
import com.nuvio.tv.ui.screens.settings.SliderSettingsItem

/** The three timings Start sets together, one by one, for people who want them exact. */
@Composable
fun ExactTimingsRows(viewModel: StreamFormatsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val timings = state.timings
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsSectionLabel(
            text = stringResource(R.string.start_exact_timings),
            description = stringResource(R.string.start_exact_timings_sub, stringResource(state.start.titleRes()))
        )
        SliderSettingsItem(
            title = stringResource(R.string.autoplay_timeout_title),
            subtitle = stringResource(R.string.autoplay_timeout_sub),
            values = PlayerSettings.STREAM_AUTOPLAY_TIMEOUT_VALUES,
            selected = timings.autoPlaySeconds,
            valueText = when (timings.autoPlaySeconds) {
                0 -> stringResource(R.string.autoplay_timeout_instant)
                PlayerSettings.STREAM_AUTOPLAY_TIMEOUT_UNLIMITED -> stringResource(R.string.autoplay_timeout_unlimited)
                else -> "${timings.autoPlaySeconds}s"
            },
            onValueChange = { viewModel.setAutoPlaySeconds(it) }
        )
        SliderSettingsItem(
            title = stringResource(R.string.addon_stream_timeout_title),
            subtitle = stringResource(R.string.addon_stream_timeout_sub),
            values = PlayerSettings.ADDON_STREAM_TIMEOUT_VALUES,
            selected = timings.addonSeconds,
            valueText = "${timings.addonSeconds}s",
            onValueChange = { viewModel.setAddonSeconds(it) }
        )
        if (AppFeaturePolicy.pluginsEnabled) {
            SliderSettingsItem(
                title = stringResource(R.string.plugin_search_timeout_title),
                subtitle = stringResource(R.string.plugin_search_timeout_sub),
                values = PlayerSettings.PLUGIN_SEARCH_TIMEOUT_VALUES,
                selected = timings.pluginSeconds,
                valueText = "${timings.pluginSeconds}s",
                onValueChange = { viewModel.setPluginSeconds(it) }
            )
        }
    }
}
