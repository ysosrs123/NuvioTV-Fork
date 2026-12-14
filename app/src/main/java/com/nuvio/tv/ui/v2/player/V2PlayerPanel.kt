package com.nuvio.tv.ui.v2.player

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.components.SurfaceKind
import com.nuvio.tv.ui.v2.components.arcSurface

/** Static player material in the look; no video backdrop capture or new Android window. */
@Composable
internal fun Modifier.v2PlayerPanel(shape: Shape = RoundedCornerShape(20.dp)): Modifier {
    val panel = arcSurface(SurfaceKind.PLAYER_PANEL, shape, Color.Black.copy(alpha = .85f))
    return if (LocalV2Appearance.current == null) panel
    else panel.focusProperties { onExit = { cancelFocusChange() } }.focusGroup()
}
