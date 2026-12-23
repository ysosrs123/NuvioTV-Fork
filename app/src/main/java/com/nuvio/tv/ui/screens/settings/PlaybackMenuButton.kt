package com.nuvio.tv.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.data.local.MenuButton
import com.nuvio.tv.ui.screens.player.remoteKeyLabel

@Composable
internal fun PlaybackMenuButtonSection(chosen: MenuButton?, onChange: (MenuButton?) -> Unit) {
    val context = LocalContext.current
    var choosing by remember { mutableStateOf(false) }
    SettingsSectionLabel(stringResource(R.string.menu_button_outside_player))
    SettingsActionRow(
        title = stringResource(R.string.menu_button_title),
        subtitle = stringResource(R.string.menu_button_subtitle),
        value = chosen?.let { remoteKeyLabel(context, it.keyCode) } ?: stringResource(R.string.remote_buttons_hold_not_set),
        onClick = { choosing = true }
    )
    if (choosing) {
        val none = SettingsPickerOption<MenuButton?>(
            null, stringResource(R.string.remote_buttons_hold_not_set), stringResource(R.string.menu_button_none_desc)
        )
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.menu_button_title),
            subtitle = stringResource(R.string.menu_button_dialog_subtitle),
            options = listOf(none) + MenuButton.entries.map { button ->
                SettingsPickerOption<MenuButton?>(button, remoteKeyLabel(context, button.keyCode), leading = {
                    Box(Modifier.size(12.dp).background(button.colour, CircleShape))
                })
            },
            selectedValue = chosen,
            width = 480.dp,
            maxHeight = 380.dp,
            onOptionSelected = {
                choosing = false
                onChange(it)
            },
            onDismiss = { choosing = false }
        )
    }
}

/** The colour printed on the remote, not a theme colour. */
private val MenuButton.colour: Color
    get() = when (this) {
        MenuButton.RED -> Color(0xFFE5484D)
        MenuButton.GREEN -> Color(0xFF46A758)
        MenuButton.YELLOW -> Color(0xFFF5D90A)
        MenuButton.BLUE -> Color(0xFF3E8BFF)
    }
