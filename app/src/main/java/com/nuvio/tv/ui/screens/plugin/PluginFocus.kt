package com.nuvio.tv.ui.screens.plugin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.tv.material3.Border
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.SwitchDefaults
import com.nuvio.tv.ui.screens.settings.isV2Settings
import com.nuvio.tv.ui.screens.settings.settingsFocusFill
import com.nuvio.tv.ui.screens.settings.settingsItemShape
import com.nuvio.tv.ui.screens.settings.settingsPillOn
import com.nuvio.tv.ui.screens.settings.settingsSilverEdge
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.appearance.PureBlackLook
import com.nuvio.tv.ui.v2.appearance.pureBlackPill
import com.nuvio.tv.ui.v2.components.nuvioV2Focus

/** [pill]: the item fills with [pluginFocusedFill], so in Pure Black it takes the pale pill and no ring. */
@Composable
internal fun Modifier.pluginFocus(shape: Shape = settingsItemShape(), pill: Boolean = false): Modifier {
    var focused by remember { mutableStateOf(false) }
    if (!isV2Settings() || pill && settingsPillOn()) return this
    return nuvioV2Focus(focused, shape, stationary = true)
        .then(if (pill) Modifier.settingsSilverEdge(focused, shape) else Modifier)
        .onFocusChanged { focused = it.hasFocus }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun pluginFocusedBorder(shape: Shape): Border =
    if (isV2Settings()) Border.None
    else Border(border = NuvioTheme.focusRing.border(NuvioTheme.spacing.xxs), shape = shape)

@Composable
internal fun pluginFocusedFill(): Color = when {
    settingsPillOn() -> pureBlackPill()
    isV2Settings() -> settingsFocusFill()
    else -> settingsFocusFill(NuvioTheme.colors.FocusBackground)
}

@Composable
internal fun pluginFocusedContent(normal: Color): Color = if (settingsPillOn()) PureBlackLook.PillText else normal

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun pluginSwitchColors(focused: Boolean) = if (focused && settingsPillOn()) {
    val dark = PureBlackLook.PillText
    SwitchDefaults.colors(
        checkedThumbColor = dark,
        checkedTrackColor = dark.copy(alpha = 0.3f),
        uncheckedThumbColor = dark.copy(alpha = 0.6f),
        uncheckedTrackColor = dark.copy(alpha = 0.12f)
    )
} else {
    SwitchDefaults.colors(
        checkedThumbColor = NuvioTheme.colors.Secondary,
        checkedTrackColor = NuvioTheme.colors.Secondary.copy(alpha = 0.3f)
    )
}
