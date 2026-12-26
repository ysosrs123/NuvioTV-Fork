package com.nuvio.tv.ui.light

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Glow
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.contentColorFor

@Immutable
@ConsistentCopyVisibility
data class CardShape internal constructor(internal val shape: Shape, internal val focused: Shape, internal val pressed: Shape)

@Immutable
@ConsistentCopyVisibility
data class CardColors internal constructor(
    internal val container: Color,
    internal val content: Color,
    internal val focusedContainer: Color,
    internal val focusedContent: Color,
    internal val pressedContainer: Color,
    internal val pressedContent: Color
)

@Immutable
@ConsistentCopyVisibility
data class CardScale internal constructor(internal val scale: Float, internal val focused: Float, internal val pressed: Float) {
    companion object {
        val None = CardScale(1f, 1f, 1f)
    }
}

@Immutable
@ConsistentCopyVisibility
data class CardBorder internal constructor(internal val border: Border, internal val focused: Border, internal val pressed: Border)

@Immutable
@ConsistentCopyVisibility
data class CardGlow internal constructor(internal val glow: Glow, internal val focused: Glow, internal val pressed: Glow)

/** The same defaults as the TV library's `CardDefaults`. */
object CardDefaults {
    private val Corner = RoundedCornerShape(8.dp)

    fun shape(shape: Shape = Corner, focusedShape: Shape = shape, pressedShape: Shape = shape) =
        CardShape(shape, focusedShape, pressedShape)

    @Composable
    @ReadOnlyComposable
    fun colors(
        containerColor: Color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor: Color = contentColorFor(containerColor),
        focusedContainerColor: Color = containerColor,
        focusedContentColor: Color = contentColorFor(focusedContainerColor),
        pressedContainerColor: Color = focusedContainerColor,
        pressedContentColor: Color = contentColorFor(pressedContainerColor)
    ) = CardColors(containerColor, contentColor, focusedContainerColor, focusedContentColor, pressedContainerColor, pressedContentColor)

    fun scale(scale: Float = 1f, focusedScale: Float = 1.1f, pressedScale: Float = scale) =
        CardScale(scale, focusedScale, pressedScale)

    @Composable
    @ReadOnlyComposable
    fun border(
        border: Border = Border.None,
        focusedBorder: Border = Border(BorderStroke(3.dp, MaterialTheme.colorScheme.border), shape = Corner),
        pressedBorder: Border = focusedBorder
    ) = CardBorder(border, focusedBorder, pressedBorder)

    fun glow(glow: Glow = Glow.None, focusedGlow: Glow = glow, pressedGlow: Glow = glow) = CardGlow(glow, focusedGlow, pressedGlow)
}

/** Takes what the TV library's `Card` takes; see [LightControl] for why it is Arc's own. */
@Composable
fun Card(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    shape: CardShape = CardDefaults.shape(),
    colors: CardColors = CardDefaults.colors(),
    scale: CardScale = CardDefaults.scale(),
    border: CardBorder = CardDefaults.border(),
    glow: CardGlow = CardDefaults.glow(),
    interactionSource: MutableInteractionSource? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val look = remember(shape, colors, scale, border, glow) {
        fun <T> three(rest: T, focused: T, pressed: T) = PerState(rest, focused, pressed, rest, rest)
        ControlLook(
            shape = three(shape.shape, shape.focused, shape.pressed),
            fill = three(colors.container, colors.focusedContainer, colors.pressedContainer),
            ink = three(colors.content, colors.focusedContent, colors.pressedContent),
            scale = three(scale.scale, scale.focused, scale.pressed),
            border = three(border.border, border.focused, border.pressed),
            glow = three(glow.glow, glow.focused, glow.pressed)
        )
    }
    LightControl(onClick, onLongClick, enabled = true, look, interactionSource, modifier) { Column(content = content) }
}
