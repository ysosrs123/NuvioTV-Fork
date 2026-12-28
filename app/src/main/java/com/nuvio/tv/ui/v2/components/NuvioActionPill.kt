package com.nuvio.tv.ui.v2.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import com.nuvio.tv.ui.light.Button
import com.nuvio.tv.ui.light.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import com.nuvio.tv.ui.theme.NuvioTheme

private val ActionPillShape = RoundedCornerShape(12.dp)
private val ActionPillPadding = PaddingValues(horizontal = 22.dp, vertical = 14.dp)

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun NuvioActionPill(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    neutralBackdrop: Boolean = false,
    stationary: Boolean = false,
    containerColor: Color? = null,
    shape: Shape = ActionPillShape,
    contentPadding: PaddingValues = ActionPillPadding,
    /** A chosen pill: the look's body with the accent edge, as [ArcOwnButton] gives a chosen chip. */
    selected: Boolean = false,
    content: @Composable RowScope.() -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val look = arcLook()
    val ownFill = containerColor == null && (look == ArcLook.PURE_BLACK || look == ArcLook.OBSIDIAN)
    val surface = if (containerColor != null) Modifier.background(containerColor, shape)
        else Modifier.arcControl(focused && enabled, shape, NuvioTheme.colors.BackgroundElevated, neutralBackdrop)
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.onFocusChanged { focused = it.isFocused }
            .then(if (containerColor == null && look == ArcLook.PURE_BLACK) Modifier
                else Modifier.nuvioV2Focus(focused, shape, stationary = stationary))
            .then(surface),
        shape = ButtonDefaults.shape(shape),
        scale = ButtonDefaults.scale(focusedScale = 1f),
        border = if (selected) ButtonDefaults.border(border = arcChosenEdge(shape), focusedBorder = Border.None) else ButtonDefaults.border(),
        colors = ButtonDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = if (ownFill) Color.Transparent
                else NuvioTheme.colors.Secondary.copy(alpha = if (look == ArcLook.FROSTED_GLASS) .16f else .24f),
            contentColor = NuvioTheme.colors.TextPrimary,
            focusedContentColor = if (containerColor == null) arcControlFocusContent(NuvioTheme.colors.TextPrimary)
                else NuvioTheme.colors.TextPrimary
        ),
        contentPadding = contentPadding,
        content = content
    )
}
