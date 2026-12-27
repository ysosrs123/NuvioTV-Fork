package com.nuvio.tv.ui.screens.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import com.nuvio.tv.ui.theme.smallText
import com.nuvio.tv.ui.v2.appearance.LocalUiScaleDecision
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.components.PlayerPanelContent

/** The Subtitles and Audio panels are as wide in both interfaces, so a file's name says more before it is cut. */
internal val PICKER_PANEL_WIDTH = 400.dp

private const val USUAL_SCREEN_DP = 960

/** Whether the screen shows no more than the usual 960 dp; on a smaller interface scale the text is small enough already. */
internal fun pickerTextShrinks(screenWidthDp: Int, scalePercent: Int): Boolean =
    screenWidthDp * 100 <= USUAL_SCREEN_DP * scalePercent.coerceAtLeast(1)

/** The content of those two panels: Nuvio Original's rows a step smaller, Arc's as they are. */
@Composable
internal fun PickerPanelContent(content: @Composable () -> Unit) {
    val shrinks = LocalV2Appearance.current == null &&
        pickerTextShrinks(LocalConfiguration.current.screenWidthDp, LocalUiScaleDecision.current.percent)
    if (!shrinks) return PlayerPanelContent(content)
    val usual = MaterialTheme.typography
    val medium = smallText(13.sp)
    val small = smallText(11.sp)
    val smaller = remember(usual, medium, small) {
        usual.copy(
            bodyMedium = usual.bodyMedium.copy(fontSize = medium, lineHeight = 18.sp),
            bodySmall = usual.bodySmall.copy(fontSize = small, lineHeight = 15.sp)
        )
    }
    MaterialTheme(colorScheme = MaterialTheme.colorScheme, shapes = MaterialTheme.shapes, typography = smaller) {
        PlayerPanelContent(content)
    }
}
