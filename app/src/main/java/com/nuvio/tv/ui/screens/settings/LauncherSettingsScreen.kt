package com.nuvio.tv.ui.screens.settings

import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.launcher.HomeMode
import com.nuvio.tv.launcher.TvKeys
import com.nuvio.tv.launcher.flag
import com.nuvio.tv.launcher.flagSet
import com.nuvio.tv.launcher.tvSettings
import com.nuvio.tv.ui.screens.detail.requestFocusAfterFrames

/**
 * TV launcher controls: make Nuvio the home the Home button and boot land on, via the
 * TvHome trampoline activity and the TvKeys accessibility service. Google TV stays
 * installed and enabled, so restoring it is always possible.
 */
@Composable
fun LauncherSettingsContent(
    initialFocusRequester: FocusRequester? = null,
    profileViewModel: ProfileSettingsViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val activeProfileId by profileViewModel.activeProfileId.collectAsStateWithLifecycle(initialValue = 1)
    val serviceConnected by TvKeys.connected.collectAsState()

    var homeEnabled by remember { mutableStateOf(context.flag("home")) }
    var overrideEnabled by remember { mutableStateOf(context.flag("override")) }
    var appsRowEnabled by remember(activeProfileId) {
        mutableStateOf(context.flag("apps.$activeProfileId", context.flag("home")))
    }
    var bootEnabled by remember { mutableStateOf(context.flag("boot", true)) }
    var wakeEnabled by remember { mutableStateOf(context.flag("wake")) }

    androidx.compose.runtime.LaunchedEffect(initialFocusRequester) {
        initialFocusRequester?.requestFocusAfterFrames()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "header") {
            SettingsDetailHeader(
                title = stringResource(R.string.launcher_title),
                subtitle = stringResource(R.string.launcher_subtitle)
            )
        }
        item(key = "override_group") {
            SettingsGroupCard(modifier = Modifier.fillMaxWidth()) {
                SettingsToggleRow(
                    title = stringResource(R.string.launcher_use_nuvio),
                    subtitle = stringResource(R.string.launcher_use_nuvio_subtitle),
                    checked = homeEnabled,
                    onToggle = {
                        val next = !homeEnabled
                        if (next) {
                            HomeMode.enable(context, activeProfileId)
                            // The Home toggle alone does nothing without the key
                            // override, so turn it on with the launcher mode.
                            context.flagSet("override", true)
                        } else {
                            HomeMode.disable(context)
                        }
                        homeEnabled = next
                        overrideEnabled = context.flag("override")
                        appsRowEnabled = context.flag("apps.$activeProfileId", context.flag("home"))
                    }
                )
                SettingsToggleRow(
                    title = stringResource(R.string.launcher_override_home),
                    subtitle = stringResource(R.string.launcher_override_home_subtitle),
                    checked = overrideEnabled,
                    enabled = homeEnabled,
                    onToggle = {
                        val next = !overrideEnabled
                        context.flagSet("override", next)
                        overrideEnabled = next
                    }
                )
                SettingsActionRow(
                    title = stringResource(R.string.launcher_service_status),
                    subtitle = stringResource(R.string.launcher_service_status_subtitle),
                    value = if (serviceConnected) {
                        stringResource(R.string.launcher_service_connected)
                    } else {
                        stringResource(R.string.launcher_service_setup_needed)
                    },
                    onClick = { context.tvSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
                )
            }
        }
        item(key = "apps_group") {
            SettingsGroupCard(modifier = Modifier.fillMaxWidth()) {
                SettingsToggleRow(
                    title = stringResource(R.string.launcher_apps_row),
                    subtitle = stringResource(R.string.launcher_apps_row_subtitle),
                    checked = appsRowEnabled,
                    enabled = homeEnabled,
                    onToggle = {
                        appsRowEnabled = !appsRowEnabled
                        context.flagSet("apps.$activeProfileId", appsRowEnabled)
                    }
                )
            }
        }
        item(key = "startup_group") {
            SettingsGroupCard(modifier = Modifier.fillMaxWidth()) {
                SettingsToggleRow(
                    title = stringResource(R.string.launcher_open_on_boot),
                    subtitle = stringResource(R.string.launcher_open_on_boot_subtitle),
                    checked = bootEnabled,
                    onToggle = {
                        bootEnabled = !bootEnabled
                        context.flagSet("boot", bootEnabled)
                    }
                )
                SettingsToggleRow(
                    title = stringResource(R.string.launcher_return_on_wake),
                    subtitle = stringResource(R.string.launcher_return_on_wake_subtitle),
                    checked = wakeEnabled,
                    enabled = homeEnabled && serviceConnected,
                    onToggle = {
                        wakeEnabled = !wakeEnabled
                        context.flagSet("wake", wakeEnabled)
                    }
                )
                SettingsActionRow(
                    title = stringResource(R.string.launcher_restore),
                    subtitle = stringResource(R.string.launcher_restore_subtitle),
                    onClick = {
                        HomeMode.disable(context)
                        homeEnabled = false
                        overrideEnabled = false
                    }
                )
            }
        }
    }
}