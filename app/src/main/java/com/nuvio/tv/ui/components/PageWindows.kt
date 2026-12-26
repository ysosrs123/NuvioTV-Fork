package com.nuvio.tv.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.v2.appearance.LocalV2Appearance
import com.nuvio.tv.ui.v2.components.ArcLook
import com.nuvio.tv.ui.v2.components.SurfaceKind
import com.nuvio.tv.ui.v2.components.arcLook
import com.nuvio.tv.ui.v2.components.arcSurface

/*
 * A pop-up or a drop-down is a window of its own, and a window starts at the box's density, not at the interface scale.
 */

/**
 * A `Dialog` drawn at Arc's interface scale. Nuvio Original's pop-ups keep the box's own size, as in [NuvioDialog], and
 * so does a page of reading text ([followsScale] off), which would be too small on a scaled down page.
 */
@Composable
fun PageDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    followsScale: Boolean = true,
    content: @Composable () -> Unit
) {
    val page = LocalDensity.current
    val scaled = followsScale && LocalV2Appearance.current != null
    Dialog(onDismissRequest, properties) {
        CompositionLocalProvider(LocalDensity provides if (scaled) page else LocalDensity.current, content = content)
    }
}

/** The screen's height in the units drawn with here: more of them when the interface is scaled down. */
@Composable
fun screenHeightHere(): Dp =
    screenHeightAt(LocalConfiguration.current.screenHeightDp, Density(LocalContext.current).density, LocalDensity.current.density)

internal fun screenHeightAt(boxHeightDp: Int, boxDensity: Float, density: Float): Dp =
    (if (density > 0f) boxHeightDp * boxDensity / density else boxHeightDp.toFloat()).dp

/** A drop-down in the look, as wide as [width] on the page and with its text at the page's size, at any interface scale. */
@Composable
fun PageDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    width: Dp,
    maxHeight: Dp = Dp.Unspecified,
    offset: DpOffset = DpOffset.Zero,
    content: @Composable ColumnScope.() -> Unit
) {
    val page = LocalDensity.current
    val scale = page.density / Density(LocalContext.current).density
    val shape = RoundedCornerShape(14.dp * scale)
    val lookDrawsIt = arcLook() != ArcLook.STANDARD
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        offset = offset,
        modifier = Modifier
            .width(width * scale)
            .then(if (maxHeight == Dp.Unspecified) Modifier else Modifier.heightIn(max = maxHeight * scale))
            .then(if (lookDrawsIt) Modifier.arcSurface(SurfaceKind.PANEL, shape, NuvioTheme.colors.BackgroundCard) else Modifier),
        shape = shape,
        containerColor = if (lookDrawsIt) Color.Transparent else NuvioTheme.colors.BackgroundCard,
        tonalElevation = 0.dp,
        shadowElevation = NuvioTheme.spacing.sm,
        border = if (lookDrawsIt) null else BorderStroke(NuvioTheme.spacing.hairline, NuvioTheme.colors.Border)
    ) {
        CompositionLocalProvider(LocalDensity provides page) { content() }
    }
}
